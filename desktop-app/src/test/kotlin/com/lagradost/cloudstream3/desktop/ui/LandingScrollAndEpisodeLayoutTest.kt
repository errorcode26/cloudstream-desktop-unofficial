package com.lagradost.cloudstream3.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.addEpisodes
import com.lagradost.cloudstream3.desktop.profile.ProfileManager
import com.lagradost.cloudstream3.desktop.ui.components.DesktopKeyboardFocusState
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.components.rememberDesktopVerticalBringIntoViewSpec
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.navigation.DefaultRootComponent
import com.lagradost.cloudstream3.desktop.ui.navigation.RootComponent
import com.lagradost.cloudstream3.desktop.ui.navigation.toConfig
import com.lagradost.cloudstream3.desktop.ui.screens.details.EpisodeListItem
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.ui.theme.DefaultLandingScreen
import com.lagradost.cloudstream3.newAnimeLoadResponse
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalTestApi::class)
class LandingScrollAndEpisodeLayoutTest {

    private lateinit var tempDataDir: File
    private var previousDataDir: String? = null

    @BeforeEach
    fun setup() {
        previousDataDir = System.getProperty("cloudstream.data.dir")
        tempDataDir = Files.createTempDirectory("cs3-landing-ep-test-").toFile()
        System.setProperty("cloudstream.data.dir", tempDataDir.absolutePath)

        DesktopDataStore.resetForTesting()
        ProfileManager.resetForTesting()
        DesktopDataStore.init()
        ProfileManager.init()
        AppearanceConfig.reloadFromDataStore()
        DesktopKeyboardFocusState.resetForTest()
    }

    @AfterEach
    fun teardown() {
        DesktopKeyboardFocusState.resetForTest()
        runBlocking { ProfileManager.awaitPendingSaves() }
        ProfileManager.resetForTesting()
        DesktopDataStore.resetForTesting()
        if (previousDataDir != null) {
            System.setProperty("cloudstream.data.dir", previousDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDataDir.deleteRecursively()
    }

    @Test
    fun `DefaultLandingScreen enum parses cleanly, persists in AppearanceConfig, and drives DefaultRootComponent`() {
        assertEquals(DefaultLandingScreen.HOME, DefaultLandingScreen.fromString(null))
        assertEquals(DefaultLandingScreen.HOME, DefaultLandingScreen.fromString("invalid"))
        assertEquals(DefaultLandingScreen.EXPLORE, DefaultLandingScreen.fromString("explore"))
        assertEquals(DefaultLandingScreen.MANGA, DefaultLandingScreen.fromString("Manga"))

        assertEquals(Config.Home, DefaultLandingScreen.HOME.toConfig())
        assertEquals(Config.Explore, DefaultLandingScreen.EXPLORE.toConfig())
        assertEquals(Config.MangaHome, DefaultLandingScreen.MANGA.toConfig())
        assertEquals(Config.Library, DefaultLandingScreen.LIBRARY.toConfig())
        assertEquals(Config.Search, DefaultLandingScreen.SEARCH.toConfig())
        assertEquals(Config.Downloads, DefaultLandingScreen.DOWNLOADS.toConfig())
        assertEquals(Config.History, DefaultLandingScreen.HISTORY.toConfig())

        AppearanceConfig.setDefaultLandingScreen(DefaultLandingScreen.EXPLORE)
        runBlocking { DesktopDataStore.awaitPendingIoForTesting() }
        AppearanceConfig.reloadFromDataStore()
        assertEquals(DefaultLandingScreen.EXPLORE, AppearanceConfig.defaultLandingScreen.value)

        val lifecycle = LifecycleRegistry()
        val root = DefaultRootComponent(
            componentContext = DefaultComponentContext(lifecycle),
            initialConfiguration = AppearanceConfig.defaultLandingScreen.value.toConfig(),
        )
        lifecycle.resume()
        try {
            assertTrue(root.childStack.value.active.instance is RootComponent.Child.Explore)

            root.bringToFront(Config.Home)
            assertEquals(2, root.childStack.value.items.size)
            assertEquals(Config.Explore, root.childStack.value.items[0].configuration)
            assertTrue(root.childStack.value.active.instance is RootComponent.Child.Home)

            root.pop()
            assertEquals(1, root.childStack.value.items.size)
            assertTrue(root.childStack.value.active.instance is RootComponent.Child.Explore)

            root.setLandingRoot(DefaultLandingScreen.MANGA.toConfig())
            assertEquals(1, root.childStack.value.items.size)
            assertTrue(root.childStack.value.active.instance is RootComponent.Child.MangaHome)
        } finally {
            lifecycle.destroy()
        }
    }

    @Test
    fun `EpisodeListItem renders episode number pill on the left side beside the thumbnail`() = runComposeUiTest {
        val provider = object : MainAPI() {
            override var name = "TestProvider"
            override var mainUrl = "https://example.invalid"
        }
        val ep = provider.newEpisode("https://example.invalid/ep4") {
            name = "A Shadow of the Past"
            season = 1
            episode = 4
            runTime = 66
            description = "An ancient secret resurfaces."
        }
        val show = runBlocking {
            provider.newAnimeLoadResponse("Sample Show", "https://example.invalid/show", TvType.TvSeries) {
                addEpisodes(DubStatus.Subbed, listOf(ep))
            }
        }

        setContent {
            MaterialTheme {
                Box(modifier = Modifier.size(1100.dp, 260.dp).testTag("ep_card_host")) {
                    EpisodeListItem(
                        ep = ep,
                        isLatest = false,
                        history = null,
                        provider = provider,
                        data = show,
                        uiState = null,
                        onPlay = {},
                        onToggleWatched = { _, _ -> },
                        onRemoveEpisodeWatched = {},
                    )
                }
            }
        }

        waitForIdle()
        onNodeWithText("S1 E4").assertIsDisplayed()
        onNodeWithText("1h 6m").assertIsDisplayed()
        onNodeWithText("A Shadow of the Past").assertIsDisplayed()

        val cardBounds = onNodeWithTag("ep_card_host").fetchSemanticsNode().boundsInRoot
        val epBadgeBounds = onNodeWithText("S1 E4").fetchSemanticsNode().boundsInRoot
        val titleBounds = onNodeWithText("A Shadow of the Past").fetchSemanticsNode().boundsInRoot

        assertTrue(
            epBadgeBounds.left < cardBounds.width * 0.55f,
            "Episode badge should sit in the left details column near thumbnail (badge.left=${epBadgeBounds.left}, cardWidth=${cardBounds.width})",
        )
        assertTrue(
            epBadgeBounds.bottom <= titleBounds.top + 4f,
            "Episode badge should appear cleanly above the episode title (badge.bottom=${epBadgeBounds.bottom}, title.top=${titleBounds.top})",
        )
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun `desktop BringIntoViewSpec ignores programmatic startup focus until keyboard mode is active`() = runComposeUiTest {
        lateinit var listState: LazyListState
        lateinit var heroBtnRequester: FocusRequester
        lateinit var belowFoldRequester: FocusRequester

        setContent {
            listState = rememberLazyListState()
            heroBtnRequester = remember { FocusRequester() }
            belowFoldRequester = remember { FocusRequester() }
            val bringIntoViewSpec = rememberDesktopVerticalBringIntoViewSpec(topClearance = 24.dp, bottomClearance = 16.dp)

            MaterialTheme {
                CompositionLocalProvider(LocalBringIntoViewSpec provides bringIntoViewSpec) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.size(600.dp, 320.dp),
                    ) {
                        item(key = "hero_section") {
                            val heroInteraction = remember { MutableInteractionSource() }
                            Box(modifier = Modifier.fillMaxWidth().height(250.dp)) {
                                Box(
                                    modifier = Modifier
                                        .size(140.dp, 40.dp)
                                        .focusRequester(heroBtnRequester)
                                        .desktopInteractiveFocus(interactionSource = heroInteraction)
                                        .clickable(interactionSource = heroInteraction, indication = null) {}
                                        .testTag("hero_btn"),
                                ) { Text("Watch Now") }
                            }
                        }
                        item(key = "below_fold_1") {
                            val interaction = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(120.dp)
                                    .focusRequester(belowFoldRequester)
                                    .desktopInteractiveFocus(interactionSource = interaction)
                                    .clickable(interactionSource = interaction, indication = null) {}
                                    .testTag("below_fold_1"),
                            ) { Text("Continue Row 1") }
                        }
                    }
                }
            }
        }

        waitForIdle()
        // Focus partially-below-fold item while still in mouse mode (isKeyboardModeActive == false): scroll must remain at 0.
        onNodeWithTag("below_fold_1").requestFocus()
        waitForIdle()
        assertEquals(0, listState.firstVisibleItemIndex)
        assertEquals(0, listState.firstVisibleItemScrollOffset)

        // Switching focus back to Hero, enabling keyboard mode, and moving focus down must scroll below_fold_1 into view.
        withContext(Dispatchers.Main) {
            heroBtnRequester.requestFocus()
            DesktopKeyboardFocusState.onKeyboardNavigation()
            belowFoldRequester.requestFocus()
        }
        waitForIdle()
        assertTrue(
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0,
            "Keyboard navigation should scroll partially off-screen focused items into view",
        )
    }
}
