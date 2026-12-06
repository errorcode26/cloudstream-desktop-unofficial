package com.lagradost.cloudstream3.desktop.ui.screens.extensions

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.lagradost.cloudstream3.desktop.ui.components.ExtensionCard
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class ExtensionPageTemplatesTest {

    @Test
    fun `ExtensionSectionHeader and ExtensionSearchToolbar display counts and clear query`() = runComposeUiTest {
        var query by mutableStateOf("anime")
        var matches by mutableStateOf(4)

        setContent {
            Column {
                ExtensionSectionHeader(
                    title = "Installed Plugins",
                    count = 12,
                    subtitle = "Manage installed extensions",
                    leadingIcon = Icons.Default.Extension,
                ) {
                    Text("HeaderAction")
                }
                ExtensionSearchToolbar(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = "Search plugins...",
                    matchCount = matches,
                )
            }
        }

        onNodeWithText("Installed Plugins").assertIsDisplayed()
        onNodeWithText("12").assertIsDisplayed()
        onNodeWithText("HeaderAction").assertIsDisplayed()
        onNodeWithText("4 matches").assertIsDisplayed()

        onNodeWithContentDescription("Clear").performClick()
        assertEquals("", query)
    }

    @Test
    fun `ExtensionUrlInstallBar gates submit on non-blank input and triggers callback`() = runComposeUiTest {
        var url by mutableStateOf("")
        var submitted by mutableStateOf(0)

        setContent {
            ExtensionUrlInstallBar(
                url = url,
                onUrlChange = { url = it },
                placeholder = "Paste repo URL...",
                buttonLabel = "Add Repo",
                statusMessage = "Repository added",
                onSubmit = { submitted++ },
            )
        }

        onNodeWithText("Add Repo").assertIsNotEnabled()
        onNodeWithText("Repository added").assertIsDisplayed()

        runOnIdle { url = "https://example.invalid/repo.json" }
        onNodeWithText("Add Repo").assertIsEnabled().performClick()
        assertEquals(1, submitted)
    }

    @Test
    fun `ExtensionRepoDetailScaffold wires back copy and remove callbacks cleanly`() = runComposeUiTest {
        var wentBack = false
        var copied = false
        var removed = false
        var search by mutableStateOf("")

        setContent {
            ExtensionRepoDetailScaffold(
                repoName = "Sample Repo",
                repoUrl = "https://example.invalid/repo.json",
                itemCount = 3,
                itemCountLabel = "Plugins",
                searchQuery = search,
                onSearchQueryChange = { search = it },
                searchPlaceholder = "Search inside Sample Repo...",
                copyLabel = "Copy JSON URL",
                copiedLabel = "Copied JSON URL!",
                onCopyUrl = { copied = true },
                onBack = { wentBack = true },
                onRemove = { removed = true },
                avatarContent = { Box {} },
            ) {
                Text("RepoBody")
            }
        }

        onNodeWithText("Sample Repo").assertIsDisplayed()
        onNodeWithText("3 Plugins").assertIsDisplayed()
        onNodeWithText("RepoBody").assertIsDisplayed()

        onNodeWithText("Copy JSON URL").performClick()
        assertTrue(copied)
        onNodeWithText("Copied JSON URL!").assertIsDisplayed()

        onNodeWithText("All Repositories").performClick()
        assertTrue(wentBack)

        onNodeWithText("Remove").performClick()
        assertTrue(removed)
    }

    @Test
    fun `ExtensionCard surfaces retry and enable controls for failed or disabled installed plugins`() = runComposeUiTest {
        var retryClicks = 0
        var enableClicks = 0

        setContent {
            Column {
                ExtensionCard(
                    name = "BrokenPlugin",
                    internalName = "broken_plugin",
                    version = 1,
                    repoName = "RepoA",
                    language = "en",
                    tvTypes = listOf("Movie"),
                    iconUrl = null,
                    isInstalled = true,
                    installStatus = "Failed (Click to Retry)",
                    isInstalling = false,
                    onInstallClick = { retryClicks++ },
                    onUninstallClick = {},
                )
                ExtensionCard(
                    name = "LazyPlugin",
                    internalName = "lazy_plugin",
                    version = 1,
                    repoName = "RepoA",
                    language = "en",
                    tvTypes = listOf("Anime"),
                    iconUrl = null,
                    isInstalled = true,
                    installStatus = "Disabled",
                    isInstalling = false,
                    onInstallClick = { enableClicks++ },
                    onUninstallClick = {},
                )
            }
        }

        onNodeWithText("Retry").assertIsDisplayed().performClick()
        onNodeWithText("Enable").assertIsDisplayed().performClick()
        assertEquals(1, retryClicks)
        assertEquals(1, enableClicks)
    }

    @Test
    fun `resolveExtensionRouteState maps deep link indices to dedicated ecosystems cleanly`() {
        assertEquals(
            ExtensionsRouteState(ecosystemIndex = 0, cloudstreamSection = ExtensionEcosystemSection.CATALOG),
            resolveExtensionRouteState(0),
        )
        assertEquals(
            ExtensionsRouteState(ecosystemIndex = 0, cloudstreamSection = ExtensionEcosystemSection.INSTALLED),
            resolveExtensionRouteState(1),
        )
        assertEquals(
            ExtensionsRouteState(ecosystemIndex = 0, cloudstreamSection = ExtensionEcosystemSection.REPOSITORIES),
            resolveExtensionRouteState(2),
        )
        assertEquals(ExtensionsRouteState(ecosystemIndex = 1), resolveExtensionRouteState(3))
        assertEquals(ExtensionsRouteState(ecosystemIndex = 2), resolveExtensionRouteState(4))
        assertEquals(
            ExtensionsRouteState(ecosystemIndex = 0, showUpdateHistory = true),
            resolveExtensionRouteState(5),
        )
    }

    @Test
    fun `ExtensionEcosystemWorkspace switches sections and RepoDirectoryCard invokes callbacks`() = runComposeUiTest {
        var activeSection by mutableStateOf(ExtensionEcosystemSection.REPOSITORIES)
        var inspected = false
        var copied = false
        var removed = false

        setContent {
            ExtensionEcosystemWorkspace(
                activeSection = activeSection,
                onSelectSection = { activeSection = it },
                repositoriesCount = 2,
                installedCount = 5,
                catalogCount = 10,
                trailingAction = { Text("Open Manga (3)") },
            ) { section ->
                when (section) {
                    ExtensionEcosystemSection.REPOSITORIES -> {
                        RepoDirectoryCard(
                            name = "Alpha Repo",
                            url = "https://example.invalid/repo.json",
                            itemCount = 7,
                            itemCountUnit = "plugins",
                            iconCandidates = emptyList(),
                            onInspect = { inspected = true },
                            onCopyUrl = { copied = true },
                            onRemove = { removed = true },
                        )
                    }
                    ExtensionEcosystemSection.INSTALLED -> Text("InstalledBody")
                    ExtensionEcosystemSection.CATALOG -> Text("CatalogBody")
                }
            }
        }

        onNodeWithText("Repositories (2)").assertIsDisplayed()
        onNodeWithText("Installed (5)").assertIsDisplayed()
        onNodeWithText("Browse Catalog (10)").assertIsDisplayed()
        onNodeWithText("Open Manga (3)").assertIsDisplayed()
        onNodeWithText("7 plugins").assertIsDisplayed()

        onNodeWithContentDescription("Copy repository URL").performClick()
        assertTrue(copied)
        onNodeWithContentDescription("Remove repository").performClick()
        assertTrue(removed)
        onNodeWithText("Alpha Repo").performClick()
        assertTrue(inspected)

        onNodeWithText("Installed (5)").performClick()
        assertEquals(ExtensionEcosystemSection.INSTALLED, activeSection)
        assertFalse(ExtensionEcosystemSection.REPOSITORIES == activeSection)
    }
}
