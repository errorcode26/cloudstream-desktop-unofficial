package com.lagradost.cloudstream3.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.arkivanov.decompose.extensions.compose.stack.Children
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.lagradost.cloudstream3.desktop.platform.DesktopPlatformWindow
import com.lagradost.cloudstream3.desktop.ui.components.DesktopNavigationTransitions
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.RootFocusCoordinator
import com.lagradost.cloudstream3.desktop.ui.components.desktopDirectionalFocusNavigation
import com.lagradost.cloudstream3.desktop.ui.components.handleBubbledEscapeKey
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.navigation.RootComponent
import com.lagradost.cloudstream3.desktop.ui.navigation.toConfig
import com.lagradost.cloudstream3.desktop.ui.screens.ComposeDetailsScreen
import com.lagradost.cloudstream3.desktop.ui.screens.ComposeHomeScreen
import com.lagradost.cloudstream3.desktop.ui.screens.ComposeLibraryScreen
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.ComposeExtensionScreen
import com.lagradost.cloudstream3.desktop.ui.screens.player.isLinuxComposeGlPlayerEnabled
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.common.storage.WatchHistory
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class VideoLaunchData(
    val links: List<com.lagradost.cloudstream3.utils.ExtractorLink> = emptyList(),
    val initialIndex: Int,
    val title: String?,
    val subtitles: List<com.lagradost.cloudstream3.SubtitleFile>,
    val startPositionMs: Long,
    val history: WatchHistory,
    val loadResponse: com.lagradost.cloudstream3.LoadResponse? = null,
    val episodes: List<com.lagradost.cloudstream3.Episode> = emptyList(),
    val enrichedLogoUrl: String? = null,
    val enrichedBackdropUrl: String? = null,
    val enrichedActors: List<com.lagradost.cloudstream3.ActorData>? = null,
    val canonicalSeed: com.lagradost.cloudstream3.desktop.metadata.CanonicalMediaSeed? = null,
    val resolvedAnilistId: Int? = null,
    val resolvedMalId: Int? = null,
    val resolvedYear: Int? = null,
    val hasMultipleSeasons: Boolean = false,
)

val LocalVideoPlayer = androidx.compose.runtime.staticCompositionLocalOf<(VideoLaunchData?) -> Unit> { { } }
val LocalVideoPlayerActive = androidx.compose.runtime.compositionLocalOf<Boolean> { false }
val LocalWindowState = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.ui.window.WindowState?> { null }
val LocalComposeWindow = androidx.compose.runtime.staticCompositionLocalOf<java.awt.Window?> { null }
val LocalRawScreenDensity = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.ui.unit.Density?> { null }

/**
 * Provides real AWT exclusive fullscreen control across the entire Compose tree.
 * Uses GraphicsDevice.setFullScreenWindow() which is the only way to get true fullscreen on Windows
 * (WindowPlacement.Fullscreen is "fake" — the OS title bar and taskbar still render on top).
 */
@androidx.compose.runtime.Stable
class FullscreenController(
    isFullscreen: Boolean,
    var toggle: () -> Unit,
    popupKey: Int = 0,
    var mainFrame: java.awt.Window? = null,
    /**
     * Tracks the main window's content-pane size in physical pixels.
     * Updated from an AWT ComponentListener on the EDT, so it always reflects
     * the true post-resize dimensions — unlike BoxWithConstraints which can
     * report stale values during the fullscreen ↔ maximized transition.
     * Zero means "not yet measured; fall back to BoxWithConstraints."
     */
    contentAreaPx: Pair<Int, Int> = Pair(0, 0),
) {
    var isFullscreen by androidx.compose.runtime.mutableStateOf(isFullscreen)
    var popupKey by androidx.compose.runtime.mutableStateOf(popupKey)
    var contentAreaPx by androidx.compose.runtime.mutableStateOf(contentAreaPx)
}
val LocalFullscreenController = androidx.compose.runtime.staticCompositionLocalOf<FullscreenController?> { null }

private enum class PlayerPresentation { Preparing, CoveringEntry, Revealing, Visible, CoveringReturn, Closing }

@androidx.compose.ui.ExperimentalComposeUiApi
@Composable
fun CloudstreamApp(rootComponent: RootComponent) {
    var currentVideo by remember { mutableStateOf<VideoLaunchData?>(null) }
    var pendingVideo by remember { mutableStateOf<VideoLaunchData?>(null) }
    var playerSession by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    var webReadySession by remember { androidx.compose.runtime.mutableLongStateOf(-1L) }
    var entranceFinishedSession by remember { androidx.compose.runtime.mutableLongStateOf(-1L) }
    var entryPaintedSession by remember { androidx.compose.runtime.mutableLongStateOf(-1L) }
    var playerPresentation by remember { mutableStateOf(PlayerPresentation.Preparing) }
    var handoffArtwork by remember { mutableStateOf<PlayerHandoffArtwork?>(null) }
    var returnCoverDrawn by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    var playerTransitionStartedAt by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    val composeOwner = LocalComposeWindow.current
    val useComposeGlPlayer = remember { isLinuxComposeGlPlayerEnabled() }
    val playerTransitionProgress = remember { Animatable(0f) }
    var isComposePlayerExiting by remember { mutableStateOf(false) }
    val reducedMotionForPlayer = DesktopNavigationTransitions.rememberReducedMotion()

    fun transitionElapsedMs() = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - playerTransitionStartedAt)

    fun requestVideo(video: VideoLaunchData?) {
        if (useComposeGlPlayer) {
            if (currentVideo != null) {
                pendingVideo = video
                if (isComposePlayerExiting) return
                playerTransitionStartedAt = System.nanoTime()
                isComposePlayerExiting = true
                playerPresentation = PlayerPresentation.Closing
            } else if (video != null) {
                pendingVideo = null
                isComposePlayerExiting = false
                playerSession++
                playerTransitionStartedAt = System.nanoTime()
                playerPresentation = PlayerPresentation.Visible
                handoffArtwork = null
                currentVideo = video
            }
            return
        }
        if (currentVideo != null) {
            pendingVideo = video
            if (playerPresentation == PlayerPresentation.CoveringReturn || playerPresentation == PlayerPresentation.Closing) return
            playerTransitionStartedAt = System.nanoTime()
            when (playerPresentation) {
                PlayerPresentation.Visible -> {
                    returnCoverDrawn = CompletableDeferred()
                    playerPresentation = PlayerPresentation.CoveringReturn
                }
                PlayerPresentation.Revealing -> {
                    // DesktopPlayerShield is already raised over the HWND seam during Revealing.
                    if (returnCoverDrawn == null) {
                        returnCoverDrawn = CompletableDeferred()
                        playerPresentation = PlayerPresentation.CoveringReturn
                    } else {
                        playerPresentation = PlayerPresentation.Closing
                    }
                }
                else -> {
                    returnCoverDrawn = null
                    playerPresentation = PlayerPresentation.Closing
                }
            }
        } else if (video != null) {
            playerSession++
            playerTransitionStartedAt = System.nanoTime()
            playerPresentation = PlayerPresentation.Preparing
            handoffArtwork = PlayerHandoffArtwork.from(video)
            currentVideo = video
        }
    }

    LaunchedEffect(useComposeGlPlayer, playerSession, currentVideo != null, isComposePlayerExiting, reducedMotionForPlayer) {
        if (!useComposeGlPlayer) return@LaunchedEffect
        if (currentVideo == null) {
            playerTransitionProgress.snapTo(0f)
            return@LaunchedEffect
        }
        if (!isComposePlayerExiting) {
            val enterMs = if (reducedMotionForPlayer) 100 else 380
            playerTransitionProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = enterMs, easing = DesktopNavigationTransitions.EmphasizedDecelerate),
            )
            AppLogger.i("Player:Handoff", "Compose GL session $playerSession entered in ${transitionElapsedMs()} ms.")
        } else {
            val exitMs = if (reducedMotionForPlayer) 90 else 260
            playerTransitionProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = exitMs, easing = DesktopNavigationTransitions.EmphasizedAccelerate),
            )
            AppLogger.i("Player:Handoff", "Compose GL session $playerSession returned in ${transitionElapsedMs()} ms.")
            val next = pendingVideo
            pendingVideo = null
            currentVideo = null
            isComposePlayerExiting = false
            requestVideo(next)
        }
    }

    LaunchedEffect(useComposeGlPlayer, playerSession, playerPresentation, webReadySession, entranceFinishedSession) {
        if (useComposeGlPlayer) return@LaunchedEffect
        if (currentVideo != null && playerPresentation == PlayerPresentation.Preparing &&
            webReadySession == playerSession && entranceFinishedSession == playerSession
        ) {
            AppLogger.i("Player:Handoff", "Session $playerSession loading screen ready in ${transitionElapsedMs()} ms.")
            val useEntryShield = composeOwner != null &&
                composeOwner.isShowing &&
                DesktopPlatformWindow.backend.supportsOverlayShield
            if (useEntryShield) {
                returnCoverDrawn = CompletableDeferred()
                playerPresentation = PlayerPresentation.CoveringEntry
            } else {
                playerPresentation = PlayerPresentation.Visible
            }
        }
    }

    LaunchedEffect(useComposeGlPlayer, playerSession, playerPresentation, currentVideo != null) {
        if (useComposeGlPlayer || currentVideo == null) return@LaunchedEffect
        when (playerPresentation) {
            PlayerPresentation.Preparing -> {
                kotlinx.coroutines.delay(10_000)
                AppLogger.w("Player:Handoff", "Session $playerSession timed out waiting for its loading screen.")
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError(
                    "The player controls did not start. Try opening the video again.",
                )
                requestVideo(null)
            }
            PlayerPresentation.CoveringEntry -> {
                // Keep SwingPanel offscreen until the layered native shield holds an opaque copy of the artwork.
                withTimeoutOrNull(600) {
                    returnCoverDrawn?.await()
                    withFrameNanos { }
                }
                playerPresentation = PlayerPresentation.Revealing
            }
            PlayerPresentation.Revealing -> {
                val targetSession = playerSession
                // Keep DesktopPlayerShield over the HWND while SwingPanel moves onto (0,0) and WebView2 commits an on-screen frame.
                withTimeoutOrNull(550) {
                    snapshotFlow { entryPaintedSession == targetSession }.first { it }
                    repeat(2) { withFrameNanos { } }
                }
                returnCoverDrawn = null
                playerPresentation = PlayerPresentation.Visible
            }
            PlayerPresentation.CoveringReturn -> {
                // Keep the HWND onscreen until Compose has drawn its opaque replacement.
                // A minimized window may never get a draw callback.
                withTimeoutOrNull(500) {
                    returnCoverDrawn?.await()
                    withFrameNanos { }
                }
                returnCoverDrawn = CompletableDeferred()
                playerPresentation = PlayerPresentation.Closing
            }
            PlayerPresentation.Closing -> {
                // Removing SwingPanel also removes its native clipping region. Wait for a new
                // draw in that region before letting the return artwork fade away.
                withTimeoutOrNull(500) {
                    returnCoverDrawn?.await()
                    repeat(2) { withFrameNanos { } }
                }
                AppLogger.i("Player:Handoff", "Session $playerSession returned to the app in ${transitionElapsedMs()} ms.")
                val next = pendingVideo
                pendingVideo = null
                currentVideo = null
                returnCoverDrawn = null
                requestVideo(next)
            }
            PlayerPresentation.Visible -> Unit
        }
    }
    val childStack by rootComponent.childStack.subscribeAsState()

    androidx.compose.runtime.DisposableEffect(rootComponent) {
        val unregister = com.lagradost.cloudstream3.desktop.ui.GlobalSearchHandler.register {
            rootComponent.bringToFront(com.lagradost.cloudstream3.desktop.ui.navigation.Config.Search)
        }
        onDispose { unregister() }
    }

    val isLightMode by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.isLightMode.collectAsState()
    val amoledMode by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.amoledMode.collectAsState()
    val themeAccent by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.themeAccent.collectAsState()
    val appThemeBackground by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.appThemeBackground.collectAsState()
    val customThemeAccent by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.customThemeAccent.collectAsState()
    val customAppThemeBackground by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.customAppThemeBackground.collectAsState()
    val uiCardOpacity by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.uiCardOpacity.collectAsState()

    val primaryColor = com.lagradost.cloudstream3.desktop.ui.theme.accentColorFromName(themeAccent, customThemeAccent)
    val desktopColors = com.lagradost.cloudstream3.desktop.ui.theme.buildDesktopColors(primaryColor, isLightMode, amoledMode, appThemeBackground, customAppThemeBackground).copy(cardOpacity = uiCardOpacity)
    val selectedFont by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.selectedFont.collectAsState()
    val typography = androidx.compose.runtime.remember(selectedFont) {
        com.lagradost.cloudstream3.desktop.ui.theme.buildTypography(
            com.lagradost.cloudstream3.desktop.ui.theme.getFontFamily(selectedFont),
        )
    }

    val profiles by com.lagradost.cloudstream3.desktop.profile.ProfileManager.profiles.collectAsState()
    val isPickerOnStartup by com.lagradost.cloudstream3.desktop.profile.ProfileManager.isPickerOnStartup.collectAsState()
    val autoSignIn by com.lagradost.cloudstream3.desktop.profile.ProfileManager.autoSignIn.collectAsState()
    val activeProfile by com.lagradost.cloudstream3.desktop.profile.ProfileManager.activeProfile.collectAsState()

    var showStartupProfileSelect by remember {
        mutableStateOf(
            if (com.lagradost.cloudstream3.desktop.profile.ProfileManager.autoSignIn.value) {
                com.lagradost.cloudstream3.desktop.profile.ProfileManager.activeProfile.value.hasPin
            } else {
                true
            },
        )
    }
    var showProfileManagerModal by remember {
        mutableStateOf(false)
    }

    LaunchedEffect(Unit) {
        if (!showStartupProfileSelect) {
            com.lagradost.cloudstream3.desktop.profile.ProfileManager.triggerWelcomeToast(
                com.lagradost.cloudstream3.desktop.profile.ProfileManager.activeProfile.value,
            )
        }
    }

    LaunchedEffect(currentVideo) {
        GlobalPlayerState.setPlaybackActive(currentVideo != null)
    }

    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.runtime.DisposableEffect(Unit) {
        val launcher: (VideoLaunchData) -> Unit = { launchData ->
            coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                requestVideo(launchData)
            }
        }
        com.lagradost.cloudstream3.desktop.ui.GlobalMediaLauncher.globalPlayerLauncher.set(launcher)
        onDispose {
            GlobalPlayerState.setPlaybackActive(false)
            com.lagradost.cloudstream3.desktop.ui.GlobalMediaLauncher.globalPlayerLauncher.set(null)
        }
    }

    val buttonShapes = com.lagradost.cloudstream3.desktop.ui.theme.rememberDesktopButtonShapes()
    val profileShapes = com.lagradost.cloudstream3.desktop.ui.theme.rememberDesktopProfileShapes()

    androidx.compose.runtime.CompositionLocalProvider(
        LocalVideoPlayer provides { launchData ->
            coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                requestVideo(launchData)
            }
        },
        LocalVideoPlayerActive provides (currentVideo != null),
        com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme provides desktopColors,
        com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes provides buttonShapes,
        com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopProfileShapes provides profileShapes,
    ) {
        com.lagradost.cloudstream3.desktop.ui.GlobalMediaLauncher.GlobalNetworkStreamDialog()

        val appColorScheme = com.lagradost.cloudstream3.desktop.ui.theme.buildColorScheme(primaryColor, desktopColors, isLightMode)

        androidx.compose.material3.MaterialTheme(colorScheme = appColorScheme, typography = typography) {
            androidx.compose.material3.Surface(
                modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                color = androidx.compose.material3.MaterialTheme.colorScheme.background,
            ) {
                androidx.compose.foundation.layout.Box(modifier = androidx.compose.ui.Modifier.fillMaxSize()) {
                    com.lagradost.cloudstream3.desktop.ui.components.UniversalUpdateDialog()
                    com.lagradost.cloudstream3.desktop.ui.components.CrashRecoveryDialog()
                    com.lagradost.cloudstream3.desktop.ui.components.WelcomeDialog()
                    com.lagradost.cloudstream3.desktop.ui.components.LinuxRuntimeSetupDialog()
                    com.lagradost.cloudstream3.desktop.ui.components.PluginFailureDialog()
                    val isShowingProfileSelector = showStartupProfileSelect || showProfileManagerModal
                    val currentIsShowingProfileSelector by rememberUpdatedState(isShowingProfileSelector)
                    val currentShowStartupProfileSelect by rememberUpdatedState(showStartupProfileSelect)
                    val currentShowProfileManagerModal by rememberUpdatedState(showProfileManagerModal)
                    val currentIsVideoOpen by rememberUpdatedState(currentVideo != null)
                    var forwardSettingsSubScreen by remember {
                        mutableStateOf<com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSubScreen?>(null)
                    }
                    LaunchedEffect(childStack.active.instance) {
                        val active = childStack.active.instance
                        if (active !is RootComponent.Child.Settings) {
                            forwardSettingsSubScreen = null
                            return@LaunchedEffect
                        }
                        snapshotFlow {
                            com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSession.activeSubScreen
                        }.collect { subScreen ->
                            if (subScreen != null) {
                                forwardSettingsSubScreen = null
                            }
                        }
                    }
                    androidx.compose.foundation.layout.Box(
                        modifier = androidx.compose.ui.Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    var backPressed = false
                                    var forwardPressed = false
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        if (currentIsVideoOpen) {
                                            backPressed = false
                                            forwardPressed = false
                                            continue
                                        }
                                        val activeChild = childStack.active.instance
                                        if (activeChild is RootComponent.Child.MangaReader) {
                                            backPressed = false
                                            forwardPressed = false
                                            continue
                                        }
                                        val btn = event.button
                                        if (btn != PointerButton.Back && btn != PointerButton.Forward) {
                                            if (event.type == PointerEventType.Exit) {
                                                backPressed = false
                                                forwardPressed = false
                                            }
                                            continue
                                        }
                                        if (com.lagradost.cloudstream3.desktop.ui.components.GlobalDialogState.isAnyDialogOpen) {
                                            event.changes.forEach { it.consume() }
                                            backPressed = false
                                            forwardPressed = false
                                            continue
                                        }
                                        when (event.type) {
                                            PointerEventType.Press -> {
                                                if (btn == PointerButton.Back) backPressed = true else forwardPressed = true
                                                event.changes.forEach { it.consume() }
                                            }
                                            PointerEventType.Release -> {
                                                val unconsumed = event.changes.any { !it.isConsumed }
                                                event.changes.forEach { it.consume() }
                                                if (!unconsumed) {
                                                    backPressed = false
                                                    forwardPressed = false
                                                    continue
                                                }
                                                when {
                                                    btn == PointerButton.Back -> {
                                                        backPressed = false
                                                        if (com.lagradost.cloudstream3.desktop.ui.components.GlobalContextMenuState.isActive) {
                                                            com.lagradost.cloudstream3.desktop.ui.components.GlobalContextMenuState.dismiss()
                                                        } else if (currentIsShowingProfileSelector) {
                                                            if (currentShowProfileManagerModal && !currentShowStartupProfileSelect) {
                                                                showProfileManagerModal = false
                                                            }
                                                        } else if (com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSession.activeSubScreen != null) {
                                                            forwardSettingsSubScreen =
                                                                com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSession.activeSubScreen
                                                            com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSession.activeSubScreen = null
                                                        } else if (activeChild is RootComponent.Child.Explore &&
                                                            activeChild.component.viewModel.uiState.value.drilledCatalog != null
                                                        ) {
                                                            activeChild.component.viewModel.onEvent(
                                                                com.lagradost.cloudstream3.desktop.explore.viewmodel.ExploreUiEvent.ReturnToShelves,
                                                            )
                                                        } else if (activeChild is RootComponent.Child.Details) {
                                                            val detailsVm = activeChild.component.api?.let {
                                                                activeChild.component.getOrCreateViewModel(it)
                                                            }
                                                            val detailsState = detailsVm?.uiState?.value
                                                            when {
                                                                detailsState?.trackers?.isDrawerOpen == true -> {
                                                                    detailsVm.onEvent(
                                                                        com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEvent.OnDismissTrackerDrawer,
                                                                    )
                                                                }
                                                                detailsState?.isPanelOpen == true -> {
                                                                    detailsVm.onEvent(
                                                                        com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEvent.OnCloseLinksPanel,
                                                                    )
                                                                }
                                                                else -> rootComponent.pop()
                                                            }
                                                        } else {
                                                            rootComponent.pop()
                                                        }
                                                    }
                                                    btn == PointerButton.Forward && (forwardPressed || unconsumed) -> {
                                                        forwardPressed = false
                                                        if (com.lagradost.cloudstream3.desktop.ui.components.GlobalContextMenuState.isActive) {
                                                            com.lagradost.cloudstream3.desktop.ui.components.GlobalContextMenuState.dismiss()
                                                        } else if (!currentIsShowingProfileSelector) {
                                                            val pendingSub = forwardSettingsSubScreen
                                                            if (activeChild is RootComponent.Child.Settings &&
                                                                com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSession.activeSubScreen == null &&
                                                                pendingSub != null
                                                            ) {
                                                                forwardSettingsSubScreen = null
                                                                com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSession.activeSubScreen = pendingSub
                                                            } else {
                                                                rootComponent.forward()
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            else -> Unit
                                        }
                                    }
                                }
                            },
                    ) {
                        val blurRadius by androidx.compose.animation.core.animateDpAsState(
                            targetValue = if (com.lagradost.cloudstream3.desktop.ui.components.GlobalDialogState.isAnyDialogOpen ||
                                com.lagradost.cloudstream3.desktop.ui.components.GlobalContextMenuState.isActive
                            ) {
                                16.dp
                            } else {
                                0.dp
                            },
                        )

                        val rootContentModifier = if (blurRadius > 0.dp) {
                            androidx.compose.ui.Modifier.fillMaxSize().blur(blurRadius)
                        } else {
                            androidx.compose.ui.Modifier.fillMaxSize()
                        }

                        val rootLayerActive = !com.lagradost.cloudstream3.desktop.ui.components.GlobalDialogState.isAnyDialogOpen &&
                            !com.lagradost.cloudstream3.desktop.ui.components.GlobalContextMenuState.isActive
                        val isVideoPlayerOpen = currentVideo != null
                        val rootBackEnabled = !isVideoPlayerOpen && rootLayerActive &&
                            (showProfileManagerModal || childStack.backStack.isNotEmpty())
                        val rootLayerRequester = remember { FocusRequester() }
                        val inputModeManager = LocalInputModeManager.current

                        val recoverRootFocus = remember(rootLayerRequester, inputModeManager) {
                            {
                                val canRecover = !com.lagradost.cloudstream3.desktop.ui.components.GlobalDialogState.isAnyDialogOpen &&
                                    !com.lagradost.cloudstream3.desktop.ui.components.GlobalContextMenuState.isActive &&
                                    currentVideo == null
                                if (!canRecover) {
                                    false
                                } else {
                                    com.lagradost.cloudstream3.desktop.ui.components.DesktopKeyboardFocusState.onKeyboardNavigation(inputModeManager)
                                    runCatching { rootLayerRequester.requestFocus() }.getOrDefault(false)
                                }
                            }
                        }
                        val fallbackEscape = remember {
                            {
                                val canHandle = !com.lagradost.cloudstream3.desktop.ui.components.GlobalDialogState.isAnyDialogOpen &&
                                    !com.lagradost.cloudstream3.desktop.ui.components.GlobalContextMenuState.isActive
                                if (!canHandle) {
                                    false
                                } else if (currentVideo != null) {
                                    if (playerPresentation == PlayerPresentation.Preparing) {
                                        requestVideo(null)
                                        true
                                    } else {
                                        false
                                    }
                                } else if (showProfileManagerModal) {
                                    showProfileManagerModal = false
                                    true
                                } else if (com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSession.activeSubScreen != null) {
                                    com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSession.activeSubScreen = null
                                    true
                                } else {
                                    val activeChild = childStack.active.instance
                                    if (activeChild is RootComponent.Child.Explore &&
                                        activeChild.component.viewModel.uiState.value.drilledCatalog != null
                                    ) {
                                        activeChild.component.viewModel.onEvent(
                                            com.lagradost.cloudstream3.desktop.explore.viewmodel.ExploreUiEvent.ReturnToShelves,
                                        )
                                        true
                                    } else if (childStack.backStack.isNotEmpty()) {
                                        rootComponent.pop()
                                        true
                                    } else {
                                        false
                                    }
                                }
                            }
                        }

                        DisposableEffect(recoverRootFocus, fallbackEscape) {
                            RootFocusCoordinator.register(recoverRootFocus, fallbackEscape)
                            onDispose {
                                RootFocusCoordinator.clear(recoverRootFocus, fallbackEscape)
                            }
                        }

                        FocusLayerBoundary(
                            active = rootLayerActive,
                            restoreFocus = true,
                            focusRequester = rootLayerRequester,
                            modifier = rootContentModifier
                                .onFocusChanged { focusState ->
                                    RootFocusCoordinator.notifyRootFocus(focusState.hasFocus)
                                }
                                .desktopDirectionalFocusNavigation(
                                    enabled = !isVideoPlayerOpen && rootLayerActive,
                                )
                                .handleBubbledEscapeKey(
                                    enabled = rootBackEnabled ||
                                        (currentVideo != null && playerPresentation == PlayerPresentation.Preparing && rootLayerActive),
                                ) {
                                    if (currentVideo != null) {
                                        requestVideo(null)
                                    } else if (showProfileManagerModal) {
                                        showProfileManagerModal = false
                                    } else if (childStack.backStack.isNotEmpty()) {
                                        rootComponent.pop()
                                    }
                                },
                        ) {
                        androidx.compose.foundation.layout.BoxWithConstraints(
                            modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                        ) {
                            val activeInstance = childStack.active.instance

                            val title = if (isShowingProfileSelector) {
                                "Profiles"
                            } else {
                                when (activeInstance) {
                                    is RootComponent.Child.Home -> "Home"
                                    is RootComponent.Child.Explore -> "Explore & Catalogs"
                                    is RootComponent.Child.History -> "Watch History"
                                    is RootComponent.Child.Search -> "Search"
                                    is RootComponent.Child.Extensions -> "Extensions"
                                    is RootComponent.Child.Library -> "Library"
                                    is RootComponent.Child.Downloads -> "Downloads"
                                    is RootComponent.Child.Settings -> "Settings"
                                    is RootComponent.Child.CategoryGrid -> activeInstance.component.title
                                    is RootComponent.Child.Details -> activeInstance.component.config.preloadedName?.let { "Details: $it" } ?: "Details"
                                    is RootComponent.Child.Person -> activeInstance.component.config.name
                                    is RootComponent.Child.Studio -> activeInstance.component.config.name
                                    is RootComponent.Child.FullCast -> "${activeInstance.component.config.mediaTitle} - Cast & Crew"
                                    is RootComponent.Child.Links -> activeInstance.component.config.loadResponse?.name?.let { "Sources: $it" } ?: "Sources"
                                    is RootComponent.Child.ProfileEdit -> if (activeInstance.component.config.profileId == null) "Create Profile" else "Edit Profile"
                                    is RootComponent.Child.MangaHome -> "Manga"
                                    is RootComponent.Child.MangaDetails -> activeInstance.component.config.manga.title
                                    is RootComponent.Child.MangaReader -> "${activeInstance.component.config.manga.title} - ${activeInstance.component.config.chapter.name}"
                                }
                            }

                            LaunchedEffect(activeInstance, currentVideo, isShowingProfileSelector) {
                                if (currentVideo == null && !isShowingProfileSelector) {
                                    when (activeInstance) {
                                        is RootComponent.Child.Details -> {
                                            val name = activeInstance.component.config.preloadedName
                                            com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Details", name)
                                        }
                                        is RootComponent.Child.Person -> {
                                            com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Person", activeInstance.component.config.name)
                                        }
                                        is RootComponent.Child.Studio -> {
                                            com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Studio", activeInstance.component.config.name)
                                        }
                                        is RootComponent.Child.FullCast -> {
                                            com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Cast & Crew", activeInstance.component.config.mediaTitle)
                                        }
                                        is RootComponent.Child.Links -> {
                                            com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Sources", activeInstance.component.config.loadResponse?.name)
                                        }
                                        is RootComponent.Child.MangaDetails -> {
                                            com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Manga", activeInstance.component.config.manga.title)
                                        }
                                        is RootComponent.Child.MangaReader -> {
                                            com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing(
                                                "Reading ${activeInstance.component.config.manga.title}",
                                                activeInstance.component.config.chapter.name,
                                            )
                                        }
                                        else -> {
                                            com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing(title)
                                        }
                                    }
                                }
                            }

                            val fullscreenController = LocalFullscreenController.current
                            val isFullscreen = fullscreenController?.isFullscreen == true
                            LaunchedEffect(isFullscreen, currentVideo) {
                                val activeVideo = currentVideo
                                if (activeVideo != null) {
                                    com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateFullscreen(isFullscreen)
                                }
                            }

                            val applySafePadding = if (isShowingProfileSelector) {
                                false
                            } else {
                                when (activeInstance) {
                                    is RootComponent.Child.Details -> false // Details manually pads itself
                                    is RootComponent.Child.Person -> false // Person manually pads itself
                                    is RootComponent.Child.Studio -> false // Studio manually pads itself
                                    is RootComponent.Child.FullCast -> false // FullCast manually pads itself
                                    is RootComponent.Child.Links -> false // Links is full-bleed
                                    is RootComponent.Child.ProfileEdit -> false // ProfileEdit is full-bleed
                                    is RootComponent.Child.MangaDetails -> false // MangaDetails uses DesktopDrilldownScaffold
                                    is RootComponent.Child.MangaReader -> false // MangaReader uses DesktopDrilldownScaffold
                                    is RootComponent.Child.Home -> false // Home needs full-bleed for Hero
                                    is RootComponent.Child.Explore -> false // Explore needs full-bleed for Hero
                                    is RootComponent.Child.Search -> false // Search manages full-width centering & dock clearance
                                    is RootComponent.Child.CategoryGrid -> false // CategoryGrid manages its own dock clearance
                                    is RootComponent.Child.MangaHome -> false // MangaHome manages its own floating header & dock clearance
                                    else -> true
                                }
                            }
                            val showDock = !isShowingProfileSelector && when (activeInstance) {
                                is RootComponent.Child.Details -> false
                                is RootComponent.Child.Person -> false
                                is RootComponent.Child.Studio -> false
                                is RootComponent.Child.FullCast -> false
                                is RootComponent.Child.Links -> false
                                is RootComponent.Child.ProfileEdit -> false
                                is RootComponent.Child.MangaDetails -> false
                                is RootComponent.Child.MangaReader -> false
                                else -> true
                            }
                            val showTopBar = !isShowingProfileSelector && when (activeInstance) {
                                is RootComponent.Child.Details -> false
                                is RootComponent.Child.Person -> false
                                is RootComponent.Child.Studio -> false
                                is RootComponent.Child.FullCast -> false
                                is RootComponent.Child.Links -> false
                                is RootComponent.Child.ProfileEdit -> false
                                is RootComponent.Child.MangaDetails -> false
                                is RootComponent.Child.MangaReader -> false
                                else -> true
                            }

                                val globalUiScale by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.globalUiScale.collectAsState()
                                val baseDensity = androidx.compose.ui.platform.LocalDensity.current
                                val rawPixelHeight = constraints.maxHeight
                                val responsiveScale = remember(rawPixelHeight, globalUiScale) {
                                    val autoRatio = when {
                                        rawPixelHeight >= 920 -> 1.0f
                                        rawPixelHeight >= 750 -> 0.94f
                                        else -> 0.88f
                                    }
                                    (globalUiScale * autoRatio).coerceIn(0.70f, 1.80f)
                                }
                                val scaledDensity = remember(baseDensity, responsiveScale) {
                                    androidx.compose.ui.unit.Density(
                                        density = baseDensity.density * responsiveScale,
                                        fontScale = baseDensity.fontScale * responsiveScale,
                                    )
                                }

                                val activeVideo = currentVideo
                                val sessionActive = activeVideo != null && handoffArtwork != null
                                val handoffContext = coil3.compose.LocalPlatformContext.current
                                val currentHandoffUiScale by rememberUpdatedState(globalUiScale)
                                var handoffBackdropState by remember(playerSession) {
                                    mutableStateOf<HandoffBackdropState>(HandoffBackdropState.Loading)
                                }
                                val bakedBackdropDeferred = remember(playerSession) {
                                    CompletableDeferred<BakedHandoffBackdrop?>()
                                }
                                val bakedFileRef = remember(playerSession) {
                                    java.util.concurrent.atomic.AtomicReference<java.io.File?>(null)
                                }
                                LaunchedEffect(useComposeGlPlayer, playerSession, sessionActive) {
                                    val artwork = handoffArtwork
                                    if (useComposeGlPlayer || !sessionActive || artwork == null) {
                                        if (handoffBackdropState is HandoffBackdropState.Loading) {
                                            handoffBackdropState = HandoffBackdropState.Fallback
                                        }
                                        bakedBackdropDeferred.complete(null)
                                        val stale = bakedFileRef.getAndSet(null)
                                        if (stale != null) {
                                            withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { stale.delete() } }
                                        }
                                        return@LaunchedEffect
                                    }
                                    val targetW = fullscreenController?.contentAreaPx?.first?.takeIf { it > 0 } ?: constraints.maxWidth
                                    val targetH = fullscreenController?.contentAreaPx?.second?.takeIf { it > 0 } ?: constraints.maxHeight
                                    val baked = runCatching {
                                        bakeHandoffBackdrop(
                                            context = handoffContext,
                                            imageLoader = coil3.SingletonImageLoader.get(handoffContext),
                                            backdropCandidates = artwork.backdropCandidates,
                                            widthPx = targetW,
                                            heightPx = targetH,
                                            density = baseDensity.density,
                                            playerZoom = currentHandoffUiScale,
                                        )
                                    }.getOrNull()
                                    if (baked != null) {
                                        val previous = bakedFileRef.getAndSet(baked.file)
                                        if (previous != null && previous != baked.file) {
                                            withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { previous.delete() } }
                                        }
                                        handoffBackdropState = HandoffBackdropState.Baked(baked)
                                    } else {
                                        handoffBackdropState = HandoffBackdropState.Fallback
                                    }
                                    bakedBackdropDeferred.complete(baked)
                                }
                                DisposableEffect(playerSession) {
                                    onDispose {
                                        bakedBackdropDeferred.complete(null)
                                        val stale = bakedFileRef.getAndSet(null)
                                        if (stale != null) {
                                            coroutineScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                                runCatching { stale.delete() }
                                            }
                                        }
                                    }
                                }
                                val isComposePlayerCovered by remember(useComposeGlPlayer) {
                                    derivedStateOf {
                                        useComposeGlPlayer &&
                                            currentVideo != null &&
                                            !isComposePlayerExiting &&
                                            playerTransitionProgress.value >= 0.999f
                                    }
                                }
                                val playerVisible = playerPresentation == PlayerPresentation.Visible
                                val coveringEntry = playerPresentation == PlayerPresentation.CoveringEntry
                                val revealingEntry = playerPresentation == PlayerPresentation.Revealing
                                val coveringReturn = playerPresentation == PlayerPresentation.CoveringReturn
                                val showPlayerSurface = useComposeGlPlayer || playerVisible || revealingEntry || coveringReturn
                                val removingCoveredPlayer = !useComposeGlPlayer && playerPresentation == PlayerPresentation.Closing && returnCoverDrawn != null
                                if (activeVideo != null && !removingCoveredPlayer) {
                                    val launchData = activeVideo
                                    val session = playerSession
                                    val hiddenOffset = -constraints.maxWidth - 1
                                    val playerTransitionShapes = remember { Array(21) { RoundedCornerShape(it.dp) } }
                                    val playerLayerModifier = if (useComposeGlPlayer) {
                                        Modifier
                                            .zIndex(1f)
                                            .graphicsLayer {
                                                val p = playerTransitionProgress.value.coerceIn(0f, 1f)
                                                alpha = if (reducedMotionForPlayer) p else (p * 1.35f).coerceIn(0f, 1f)
                                                if (!reducedMotionForPlayer) {
                                                    val s = 0.93f + 0.07f * p
                                                    scaleX = s
                                                    scaleY = s
                                                    val radiusIdx = ((1f - p) * 20f).toInt().coerceIn(0, 20)
                                                    shape = playerTransitionShapes[radiusIdx]
                                                    clip = radiusIdx > 0
                                                    shadowElevation = (1f - p) * 24f
                                                }
                                            }
                                    } else {
                                        Modifier
                                            .zIndex(if (playerVisible || revealingEntry) 1f else 0f)
                                            .offset { IntOffset(if (showPlayerSurface) 0 else hiddenOffset, 0) }
                                    }
                                    androidx.compose.runtime.key(session) {
                                        val playerViewModel = remember {
                                            com.lagradost.cloudstream3.desktop.ui.screens.player.EmbeddedPlayerViewModel()
                                        }
                                        com.lagradost.cloudstream3.desktop.ui.screens.player.EmbeddedVideoPlayer(
                                            launchData = launchData,
                                            initialLogoCandidates = handoffArtwork?.logoCandidates.orEmpty(),
                                            viewModel = playerViewModel,
                                            modifier = playerLayerModifier,
                                            bakedBackdropUri = (handoffBackdropState as? HandoffBackdropState.Baked)?.backdrop?.fileUri,
                                            awaitBakedBackdropUri = { bakedBackdropDeferred.await()?.fileUri },
                                            isPresentationVisible = showPlayerSurface,
                                            isHandoffShieldActive = !useComposeGlPlayer && revealingEntry,
                                            isExiting = if (useComposeGlPlayer) isComposePlayerExiting else (playerPresentation == PlayerPresentation.Closing),
                                            onPresentationReady = {
                                                if (!useComposeGlPlayer && playerSession == session && playerPresentation == PlayerPresentation.Preparing) {
                                                    webReadySession = session
                                                }
                                            },
                                            onPresentationPainted = {
                                                if (!useComposeGlPlayer && playerSession == session && playerPresentation == PlayerPresentation.Revealing) {
                                                    entryPaintedSession = session
                                                }
                                            },
                                            onClose = {
                                                val alreadyClosing = if (useComposeGlPlayer) isComposePlayerExiting else (coveringReturn || playerPresentation == PlayerPresentation.Closing)
                                                if (playerSession == session && !alreadyClosing) {
                                                    val exhausted = playerViewModel.uiState.value.phase as? com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerPhase.Exhausted
                                                    if (exhausted != null && exhausted.reason.isNotBlank()) {
                                                        com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError("Playback Failed: ${exhausted.reason}")
                                                    }
                                                    requestVideo(null)
                                                }
                                            },
                                            onError = { err ->
                                                com.lagradost.cloudstream3.desktop.DesktopErrorReporter.report("Player Error: $err")
                                            },
                                        )
                                    }
                                }
                                RetainedBrowsingLayer(
                                    covered = if (useComposeGlPlayer) isComposePlayerCovered else (activeVideo != null && (playerVisible || revealingEntry)),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .then(
                                                if (useComposeGlPlayer) {
                                                    Modifier
                                                        .graphicsLayer {
                                                            val p = playerTransitionProgress.value.coerceIn(0f, 1f)
                                                            if (!reducedMotionForPlayer && p > 0f) {
                                                                val s = 1f - 0.045f * p
                                                                scaleX = s
                                                                scaleY = s
                                                            }
                                                        }
                                                        .drawWithContent {
                                                            drawContent()
                                                            val p = playerTransitionProgress.value.coerceIn(0f, 1f)
                                                            if (p > 0.001f) {
                                                                drawRect(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.62f * p))
                                                            }
                                                        }
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                    ) {
                                    CompositionLocalProvider(
                                        androidx.compose.ui.platform.LocalDensity provides scaledDensity,
                                        LocalRawScreenDensity provides baseDensity,
                                    ) {
                                    DesktopAppShell(
                                        onNavigate = { config -> rootComponent.bringToFront(config) },
                                        onBack = { rootComponent.pop() },
                                        title = title,
                                        homeUiState = if (!isShowingProfileSelector) {
                                            (activeInstance as? RootComponent.Child.Home)?.component?.viewModel?.uiState?.collectAsState()?.value
                                        } else {
                                            null
                                        },
                                        homeActionDispatcher = if (!isShowingProfileSelector) {
                                            { ev -> (activeInstance as? RootComponent.Child.Home)?.component?.viewModel?.onEvent(ev) }
                                        } else {
                                            null
                                        },
                                        showDock = showDock,
                                        showTopBar = showTopBar,
                                        applySafePadding = applySafePadding,
                                        onOpenProfileManager = { showProfileManagerModal = true },
                                        browsingActive = if (useComposeGlPlayer) (activeVideo == null || isComposePlayerExiting) else (activeVideo == null || returnCoverDrawn != null),
                                    ) {
                                        if (isShowingProfileSelector) {
                                            FocusLayerBoundary(
                                                active = rootLayerActive && !isVideoPlayerOpen,
                                                restoreFocus = true,
                                                requestFocusWhenActive = rootLayerActive && !isVideoPlayerOpen,
                                                modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                                            ) {
                                                com.lagradost.cloudstream3.desktop.ui.screens.profile.ProfileSelectScreen(
                                                    onNavigateHome = {
                                                        val targetLanding = com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.defaultLandingScreen.value.toConfig()
                                                        if (showStartupProfileSelect) {
                                                            if (rootComponent is com.lagradost.cloudstream3.desktop.ui.navigation.DefaultRootComponent) {
                                                                rootComponent.setLandingRoot(targetLanding)
                                                            } else {
                                                                rootComponent.replaceAll(targetLanding)
                                                            }
                                                        }
                                                        showStartupProfileSelect = false
                                                        showProfileManagerModal = false
                                                        com.lagradost.cloudstream3.desktop.profile.ProfileManager.triggerWelcomeToast(
                                                            com.lagradost.cloudstream3.desktop.profile.ProfileManager.activeProfile.value,
                                                        )
                                                    },
                                                )
                                            }
                                        } else {
                                            val reducedMotion = DesktopNavigationTransitions.rememberReducedMotion()
                                            Children(
                                                stack = childStack,
                                                modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                                                animation = remember(reducedMotion) {
                                                    DesktopNavigationTransitions.rootStackAnimation(reducedMotion)
                                                },
                                            ) {
                                                val isChildActive = (it.instance == activeInstance) && rootLayerActive && !isVideoPlayerOpen
                                                FocusLayerBoundary(
                                                    active = isChildActive,
                                                    restoreFocus = true,
                                                    requestFocusWhenActive = isChildActive,
                                                    modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                                                ) {
                                                when (val child = it.instance) {
                                                    is RootComponent.Child.Details -> {
                                                        val api by child.component.apiState.collectAsState()
                                                        val isMounting by child.component.isMountingState.collectAsState()
                                                        val activeApi = api
                                                        if (activeApi != null) {
                                                            val vm = child.component.getOrCreateViewModel(activeApi)
                                                            ComposeDetailsScreen(
                                                                onBack = { rootComponent.pop() },
                                                                onNavigate = { config -> rootComponent.bringToFront(config) },
                                                                viewModel = vm,
                                                                autoPlay = child.component.config.autoPlay,
                                                            )
                                                        } else {
                                                            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                                                if (isMounting) {
                                                                    com.lagradost.cloudstream3.desktop.ui.components.DesktopLoadingIndicator(
                                                                        label = "Mounting extension ${child.component.config.providerName}...",
                                                                        size = 36.dp,
                                                                    )
                                                                } else {
                                                                    Column(
                                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                                        verticalArrangement = Arrangement.spacedBy(14.dp),
                                                                    ) {
                                                                        Text(
                                                                            text = "Extension '${child.component.config.providerName}' is not installed or could not be loaded.",
                                                                            color = androidx.compose.ui.graphics.Color(0xFF94A3B8),
                                                                            fontSize = 13.sp,
                                                                        )
                                                                        com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton(onClick = { rootComponent.pop() }) {
                                                                            Text("Go Back")
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }

                                                    is RootComponent.Child.Home -> {

                                                        ComposeHomeScreen(
                                                            onNavigate = { config -> rootComponent.bringToFront(config) },
                                                            viewModel = child.component.viewModel,
                                                        )
                                                    }
                                                    is RootComponent.Child.Explore -> {
                                                        com.lagradost.cloudstream3.desktop.explore.ui.ExploreScreen(
                                                            onNavigate = { config -> rootComponent.bringToFront(config) },
                                                            viewModel = child.component.viewModel,
                                                        )
                                                    }
                                                    is RootComponent.Child.History -> {
                                                        com.lagradost.cloudstream3.desktop.ui.screens.ComposeHistoryScreen(
                                                            onNavigate = { rootComponent.bringToFront(it) },
                                                            viewModel = child.component.viewModel,
                                                        )
                                                    }
                                                    is RootComponent.Child.Search -> {
                                                        com.lagradost.cloudstream3.desktop.ui.screens.search.ComposeSearchScreen(
                                                            onNavigate = { config -> rootComponent.bringToFront(config) },
                                                            viewModel = child.component.viewModel,
                                                        )
                                                    }
                                                    is RootComponent.Child.Extensions -> {
                                                        ComposeExtensionScreen(
                                                            onNavigate = { config -> rootComponent.bringToFront(config) },
                                                            initialTab = child.component.initialTab,
                                                            viewModel = child.component.viewModel,
                                                            mihonViewModel = child.component.mihonViewModel,
                                                        )
                                                    }
                                                    is RootComponent.Child.Library -> {
                                                        ComposeLibraryScreen(
                                                            onNavigate = { rootComponent.bringToFront(it) },
                                                            viewModel = child.component.viewModel,
                                                        )
                                                    }
                                                    is RootComponent.Child.Downloads -> {
                                                        val launchPlayer = LocalVideoPlayer.current
                                                        val scope = androidx.compose.runtime.rememberCoroutineScope()
                                                        com.lagradost.cloudstream3.desktop.ui.screens.downloads.DownloadsScreen(
                                                            viewModel = child.component.viewModel,
                                                            onOpenMangaSeries = { summary ->
                                                                rootComponent.bringToFront(
                                                                    Config.MangaDetails(
                                                                        sourceId = summary.sourceId,
                                                                        sourceName = summary.sourceName,
                                                                        manga = summary.manga,
                                                                    ),
                                                                )
                                                            },
                                                            onReadMangaChapter = { summary, chapterTask ->
                                                                val asc = summary.chapters.map { it.chapter }
                                                                rootComponent.bringToFront(
                                                                    Config.MangaReader(
                                                                        sourceId = summary.sourceId,
                                                                        sourceName = summary.sourceName,
                                                                        manga = summary.manga,
                                                                        chapter = chapterTask.chapter,
                                                                        chapters = asc,
                                                                        initialPageIndex = 0,
                                                                    ),
                                                                )
                                                            },
                                                            onPlayOffline = { task ->
                                                                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                                                    val file = java.io.File(task.filePath)
                                                                    if (file.exists()) {
                                                                        val offlineLink = com.lagradost.cloudstream3.utils.newExtractorLink(
                                                                            source = "Downloaded (Offline)",
                                                                            name = task.displayTitle,
                                                                            url = file.absolutePath,
                                                                            type = if (file.name.contains(".m3u8", ignoreCase = true)) com.lagradost.cloudstream3.utils.ExtractorLinkType.M3U8 else com.lagradost.cloudstream3.utils.ExtractorLinkType.VIDEO,
                                                                        ) {
                                                                            this.referer = ""
                                                                            this.quality = task.quality
                                                                        }

                                                                        val allCompletedTasks = child.component.viewModel.uiState.value.completedTasks
                                                                            .filter { it.showName == task.showName }
                                                                            .sortedWith(compareBy({ it.season ?: 1 }, { it.episode ?: 1 }))

                                                                        val siblingEpisodes = allCompletedTasks.map { createOfflineEpisode(it) }

                                                                        launchPlayer(
                                                                            VideoLaunchData(
                                                                                links = listOf(offlineLink),
                                                                                initialIndex = 0,
                                                                                title = task.displayTitle,
                                                                                subtitles = emptyList(),
                                                                                startPositionMs = 0L,
                                                                                history = WatchHistory(
                                                                                    parentId = "p${DesktopDataStore.activeProfileId}_offline_${task.showName.hashCode()}",
                                                                                    showName = task.showName,
                                                                                    showUrl = task.filePath,
                                                                                    apiName = "Offline",
                                                                                    posterUrl = task.posterUrl,
                                                                                    episodeThumbnailUrl = null,
                                                                                    screenshotUrl = null,
                                                                                    episode = task.episode,
                                                                                    season = task.season,
                                                                                    episodeId = task.filePath,
                                                                                    position = 0L,
                                                                                    duration = 0L,
                                                                                    updateTime = System.currentTimeMillis(),
                                                                                    episodeName = task.cleanEpisodeTitle ?: task.episodeTitle,
                                                                                ),
                                                                                episodes = siblingEpisodes,
                                                                                enrichedBackdropUrl = task.backdropUrl,
                                                                            ),
                                                                        )
                                                                    }
                                                                }
                                                            },
                                                        )
                                                    }
                                                    is RootComponent.Child.Settings -> {
                                                        com.lagradost.cloudstream3.desktop.ui.screens.settings.ComposeSettingsScreen(
                                                            onNavigate = { config -> rootComponent.bringToFront(config) },
                                                            viewModel = child.component.viewModel,
                                                        )
                                                    }
                                                    is RootComponent.Child.CategoryGrid -> {
                                                        val api by child.component.apiState.collectAsState()
                                                        val isMounting by child.component.isMountingState.collectAsState()
                                                        val activeApi = api
                                                        if (activeApi != null) {
                                                            val items = com.lagradost.cloudstream3.desktop.ui.screens.CategoryGridCache.get(child.component.providerName, child.component.title) ?: emptyList()
                                                            com.lagradost.cloudstream3.desktop.ui.screens.ComposeCategoryGridScreen(onNavigate = { rootComponent.bringToFront(it) }, onBack = { rootComponent.pop() }, activeApi, child.component.title, items)
                                                        } else {
                                                            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                                                if (isMounting) {
                                                                    com.lagradost.cloudstream3.desktop.ui.components.DesktopLoadingIndicator(
                                                                        label = "Mounting extension ${child.component.providerName}...",
                                                                        size = 36.dp,
                                                                    )
                                                                } else {
                                                                    Column(
                                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                                        verticalArrangement = Arrangement.spacedBy(14.dp),
                                                                    ) {
                                                                        Text(
                                                                            text = "Extension '${child.component.providerName}' is not installed or could not be loaded.",
                                                                            color = androidx.compose.ui.graphics.Color(0xFF94A3B8),
                                                                            fontSize = 13.sp,
                                                                        )
                                                                        com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton(onClick = { rootComponent.pop() }) {
                                                                            Text("Go Back")
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                    is RootComponent.Child.Person -> {
                                                        com.lagradost.cloudstream3.desktop.ui.screens.person.PersonScreen(
                                                            name = child.component.config.name,
                                                            image = child.component.config.image,
                                                            tmdbId = child.component.config.tmdbId,
                                                            backdropUrl = child.component.config.backdropUrl,
                                                            onBack = { rootComponent.pop() },
                                                            onNavigate = { config -> rootComponent.bringToFront(config) },
                                                            viewModel = child.component.viewModel,
                                                        )
                                                    }
                                                    is RootComponent.Child.Studio -> {
                                                        com.lagradost.cloudstream3.desktop.ui.screens.studio.StudioScreen(
                                                            name = child.component.config.name,
                                                            companyId = child.component.config.companyId,
                                                            logoUrl = child.component.config.logoUrl,
                                                            originCountry = child.component.config.originCountry,
                                                            isNetwork = child.component.config.isNetwork,
                                                            backdropUrl = child.component.config.backdropUrl,
                                                            onBack = { rootComponent.pop() },
                                                            onNavigate = { config -> rootComponent.bringToFront(config) },
                                                            viewModel = child.component.viewModel,
                                                        )
                                                    }
                                                    is RootComponent.Child.FullCast -> {
                                                        val api = child.component.config.providerName?.let { com.lagradost.cloudstream3.APIHolder.getApiFromNameNull(it) }
                                                        com.lagradost.cloudstream3.desktop.ui.screens.details.FullCastScreen(
                                                            mediaTitle = child.component.config.mediaTitle,
                                                            provider = api,
                                                            onBack = { rootComponent.pop() },
                                                            onNavigate = { config -> rootComponent.bringToFront(config) },
                                                            viewModel = child.component.viewModel,
                                                            backdropUrl = child.component.config.backdropUrl,
                                                        )
                                                    }
                                                    is RootComponent.Child.Links -> {
                                                        val comp = child.component
                                                        val api = comp.api
                                                        if (api != null) {
                                                            com.lagradost.cloudstream3.desktop.ui.screens.ComposeLinksScreen(
                                                                provider = api,
                                                                dataUrl = comp.config.dataUrl,
                                                                history = comp.config.history,
                                                                loadResponse = comp.config.loadResponse,
                                                                enrichedActors = comp.config.enrichedActors,
                                                                enrichedLogoUrl = comp.config.enrichedLogoUrl,
                                                                enrichedBackdropUrl = comp.config.enrichedBackdropUrl,
                                                                canonicalSeed = comp.config.canonicalSeed,
                                                                resolvedAnilistId = comp.config.resolvedAnilistId,
                                                                resolvedMalId = comp.config.resolvedMalId,
                                                                resolvedYear = comp.config.resolvedYear,
                                                                hasMultipleSeasons = comp.config.hasMultipleSeasons,
                                                                onBack = { rootComponent.pop() },
                                                            )
                                                        }
                                                    }
                                                    is RootComponent.Child.ProfileEdit -> {
                                                        com.lagradost.cloudstream3.desktop.ui.screens.profile.ProfileEditScreen(
                                                            viewModel = child.component.viewModel,
                                                            onBack = { rootComponent.pop() },
                                                        )
                                                    }
                                                    is RootComponent.Child.MangaHome -> {
                                                        com.lagradost.cloudstream3.desktop.ui.screens.manga.MangaHomeScreen(
                                                            viewModel = child.component.viewModel,
                                                            onNavigate = { config -> rootComponent.bringToFront(config) },
                                                        )
                                                    }
                                                    is RootComponent.Child.MangaDetails -> {
                                                        com.lagradost.cloudstream3.desktop.ui.screens.manga.MangaDetailsScreen(
                                                            viewModel = child.component.viewModel,
                                                            onBack = { rootComponent.pop() },
                                                            onNavigate = { config -> rootComponent.bringToFront(config) },
                                                        )
                                                    }
                                                    is RootComponent.Child.MangaReader -> {
                                                        com.lagradost.cloudstream3.desktop.ui.screens.manga.MangaReaderScreen(
                                                            viewModel = child.component.viewModel,
                                                            onBack = { rootComponent.pop() },
                                                        )
                                                    }
                                                }
                                                }
                                            }
                                        }
                                    }
                                    }
                                }
                                if (!useComposeGlPlayer) {
                                    androidx.compose.runtime.key(playerSession) {
                                        val session = playerSession
                                        PlayerHandoffOverlay(
                                            artwork = handoffArtwork,
                                            preparing = activeVideo != null && (playerPresentation == PlayerPresentation.Preparing || coveringEntry),
                                            playerVisible = activeVideo != null && (playerVisible || revealingEntry),
                                            playerZoom = globalUiScale,
                                            bakedBackdropState = handoffBackdropState,
                                            returnCoverDrawn = returnCoverDrawn,
                                            showNativeReturnCover = coveringReturn || coveringEntry,
                                            onEntranceFinished = { entranceFinishedSession = session },
                                        )
                                    }
                                }
                            }
                        }
                        }

                        // Context Menu Overlay (unblurred)
                        com.lagradost.cloudstream3.desktop.ui.components.ContextMenuOverlay()

                        // Extension Warmup Floating Pill Overlay
                        com.lagradost.cloudstream3.desktop.ui.components.PluginWarmupOverlay(
                            modifier = androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.TopCenter),
                        )

                        // Global Toast & Notification Overlay
                        com.lagradost.cloudstream3.desktop.ui.components.GlobalToastOverlay(isVideoPlaying = (currentVideo != null))
                    }

                    // Global Development Unit Watermark (hidden while the video player is active)
                    if (currentVideo == null) {
                        GlobalDevelopmentWatermark(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = 14.dp, bottom = 10.dp)
                                .zIndex(99f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GlobalDevelopmentWatermark(modifier: Modifier = Modifier) {
    val dateStr = remember {
        java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy.MM.dd"))
    }
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .alpha(0.40f),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
            val channel = remember { com.lagradost.cloudstream3.desktop.AppConfig.releaseChannel() }
            Text(
                text = "${channel.label} • v${com.lagradost.cloudstream3.desktop.AppConfig.APP_VERSION} • $dateStr",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    letterSpacing = 0.5.sp,
                ),
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Suppress("DEPRECATION_ERROR")
private fun createOfflineEpisode(task: com.lagradost.cloudstream3.desktop.downloader.DownloadTask): com.lagradost.cloudstream3.Episode {
    return com.lagradost.cloudstream3.Episode(
        data = task.filePath,
        name = task.cleanEpisodeTitle ?: task.episodeTitle ?: "Episode ${task.episode ?: 1}",
        season = task.season,
        episode = task.episode,
        posterUrl = task.posterUrl,
    )
}
