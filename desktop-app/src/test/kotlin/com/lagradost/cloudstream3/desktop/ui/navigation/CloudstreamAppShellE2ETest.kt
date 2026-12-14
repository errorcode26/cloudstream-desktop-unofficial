package com.lagradost.cloudstream3.desktop.ui.navigation

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.lagradost.cloudstream3.desktop.metadata.MetadataConfig
import com.lagradost.cloudstream3.desktop.parseSmokeTestOptions
import com.lagradost.cloudstream3.desktop.profile.ProfileManager
import com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager
import com.lagradost.cloudstream3.desktop.ui.CloudstreamApp
import com.lagradost.cloudstream3.desktop.ui.components.GlobalDialogState
import com.lagradost.cloudstream3.desktop.ui.components.LinuxRuntimeSetupState
import com.lagradost.cloudstream3.desktop.ui.components.WelcomeDialogState
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class CloudstreamAppShellE2ETest {

    private lateinit var tempDataDir: File
    private var previousDataDir: String? = null
    private var previousLinuxRuntimeEnabled = true
    private var previousLinuxRuntimeDismissed = false

    @BeforeEach
    fun setup() {
        previousDataDir = System.getProperty("cloudstream.data.dir")
        tempDataDir = Files.createTempDirectory("cs3-shell-e2e-").toFile()
        System.setProperty("cloudstream.data.dir", tempDataDir.absolutePath)

        DesktopDataStore.resetForTesting()
        ProfileManager.resetForTesting()
        DesktopDataStore.init()
        DesktopDataStore.setKey("cs_desktop_auto_sign_in_startup", true)
        ProfileManager.init()
        AppearanceConfig.reloadFromDataStore()
        MetadataConfig.reloadFromDataStore()
        WelcomeDialogState.isManuallyOpened = false
        GlobalDialogState.activeDialogCount = 0
        previousLinuxRuntimeEnabled = LinuxRuntimeSetupState.isEnabled
        previousLinuxRuntimeDismissed = LinuxRuntimeSetupState.isDismissedForSession
        LinuxRuntimeSetupState.isEnabled = false
        LinuxRuntimeSetupState.isDismissedForSession = false
    }

    @AfterEach
    fun teardown() {
        runBlocking { ProfileManager.awaitPendingSaves() }
        DesktopRepositoryManager.clearCaches()
        ProfileManager.resetForTesting()
        DesktopDataStore.resetForTesting()
        WelcomeDialogState.isManuallyOpened = false
        GlobalDialogState.activeDialogCount = 0
        LinuxRuntimeSetupState.isEnabled = previousLinuxRuntimeEnabled
        LinuxRuntimeSetupState.isDismissedForSession = previousLinuxRuntimeDismissed
        if (previousDataDir != null) {
            System.setProperty("cloudstream.data.dir", previousDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDataDir.deleteRecursively()
    }

    @Test
    fun `smoke CLI parser extracts data dir, clamped timeout, and require-mpv flags`() {
        val prevRequireMpv = System.getProperty("cloudstream.requireMpv")
        val prevSmokeProp = System.getProperty("cloudstream.smoke.test")
        try {
            System.clearProperty("cloudstream.requireMpv")
            System.clearProperty("cloudstream.smoke.test")

            val opts = parseSmokeTestOptions(
                arrayOf(
                    "--smoke-test",
                    "--smoke-data-dir=C:\\temp\\smoke",
                    "--smoke-timeout-ms=1000",
                    "--require-mpv",
                ),
            )
            assertTrue(opts.enabled)
            assertEquals("C:\\temp\\smoke", opts.dataDir)
            assertEquals(5_000L, opts.timeoutMs)
            assertTrue(opts.requireMpv)

            val defaultOpts = parseSmokeTestOptions(emptyArray())
            assertFalse(defaultOpts.enabled)
            assertFalse(defaultOpts.requireMpv)
            assertEquals(30_000L, defaultOpts.timeoutMs)

            val autoDirOpts = parseSmokeTestOptions(arrayOf("--smoke-test"))
            assertTrue(autoDirOpts.enabled)
            assertNotNull(autoDirOpts.dataDir)
        } finally {
            if (prevRequireMpv != null) System.setProperty("cloudstream.requireMpv", prevRequireMpv) else System.clearProperty("cloudstream.requireMpv")
            if (prevSmokeProp != null) System.setProperty("cloudstream.smoke.test", prevSmokeProp) else System.clearProperty("cloudstream.smoke.test")
        }
    }

    @Test
    fun `CloudstreamApp shell mounts Home, dismisses WelcomeDialog, and navigates tabs cleanly`() = runComposeUiTest {
        lateinit var lifecycle: LifecycleRegistry
        lateinit var root: DefaultRootComponent
        withContext(Dispatchers.Main) {
            lifecycle = LifecycleRegistry()
            root = DefaultRootComponent(DefaultComponentContext(lifecycle))
            lifecycle.resume()
        }

        try {
            setContent {
                CloudstreamApp(rootComponent = root)
            }

            waitForIdle()
            onNodeWithText("Welcome to CloudStream Desktop").assertIsDisplayed()
            assertTrue(GlobalDialogState.isAnyDialogOpen, "WelcomeDialog should mark GlobalDialogState open")

            onNodeWithText("Close").performClick()
            waitUntil(timeoutMillis = 5_000L) { !GlobalDialogState.isAnyDialogOpen }
            waitForIdle()

            assertTrue(root.childStack.value.active.instance is RootComponent.Child.Home)
            assertTrue(
                onAllNodesWithContentDescription("Home").fetchSemanticsNodes().isNotEmpty(),
                "Navigation dock should render Home tab icon",
            )

            onAllNodesWithContentDescription("Search")[0].performClick()
            waitForIdle()
            assertTrue(root.childStack.value.active.instance is RootComponent.Child.Search)
            onNodeWithText("Search catalog addons (movies, series, anime)...").assertIsDisplayed()

            onAllNodesWithContentDescription("Library")[0].performClick()
            waitForIdle()
            assertTrue(root.childStack.value.active.instance is RootComponent.Child.Library)
            onNodeWithText("Local Bookmarks").assertIsDisplayed()

            // Extensions is excluded from default dock icons (DockItemKey.DEFAULT_DISABLED), so navigate directly.
            withContext(Dispatchers.Main) { root.bringToFront(Config.Extensions()) }
            waitForIdle()
            assertTrue(root.childStack.value.active.instance is RootComponent.Child.Extensions)
            onNodeWithText("CloudStream").assertIsDisplayed()
            onNodeWithText("Stremio Addons").assertIsDisplayed()
            onNodeWithText("Mihon Manga").assertIsDisplayed()

            // Top-level destinations are anchored directly to [Home, tab], so a single pop returns to Home.
            withContext(Dispatchers.Main) { root.pop() }
            waitForIdle()
            assertTrue(root.childStack.value.active.instance is RootComponent.Child.Home)
        } finally {
            withContext(Dispatchers.Main) { lifecycle.destroy() }
        }
    }
}
