package com.lagradost.cloudstream3.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.desktop.stremio.ManagedStremioAddon
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopChipFlowRow
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTitleBadgeRow
import com.lagradost.cloudstream3.desktop.ui.components.ExtensionCard
import com.lagradost.cloudstream3.desktop.ui.components.PluginUpdateGridCard
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.ExtensionAdaptiveGrid
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.ExtensionSearchToolbar
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.ExtensionSectionHeader
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.RepoDirectoryCard
import com.lagradost.cloudstream3.desktop.ui.screens.settings.AddonItemCard
import com.lagradost.common.storage.PluginUpdateRecord
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class UiLayoutGeometryRegressionTest {

    private fun extractTextLayout(node: SemanticsNode): TextLayoutResult {
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)
        assertNotNull(action, "SemanticsActions.GetTextLayoutResult missing for text node '${node.config.getOrNull(SemanticsProperties.Text)}'")
        val results = mutableListOf<TextLayoutResult>()
        val ok = action.action?.invoke(results) == true
        assertTrue(ok && results.isNotEmpty(), "Failed to extract TextLayoutResult for text node.")
        return results.first()
    }

    private fun assertAllMatchingTextsSingleLineAndContained(
        nodes: List<SemanticsNode>,
        labelsToVerify: Set<String>,
        containerBounds: Rect? = null,
        viewportLabel: String,
        allowHorizontalEllipsisFor: Set<String> = emptySet(),
    ) {
        val matchedLabels = mutableSetOf<String>()
        nodes.forEach { node ->
            val texts = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            val hit = texts.firstOrNull { text ->
                labelsToVerify.any { expected -> text == expected || text.startsWith(expected) }
            } ?: return@forEach

            matchedLabels += hit
            val layout = extractTextLayout(node)
            val isExpectingEllipsis = allowHorizontalEllipsisFor.any { hit == it || hit.startsWith(it) }
            assertEquals(
                expected = 1,
                actual = layout.lineCount,
                message = "[$viewportLabel] Pill/header text '$hit' wrapped onto ${layout.lineCount} lines " +
                    "(size=${layout.size}, multiH=${layout.multiParagraph.height}, bounds=${node.boundsInRoot}).",
            )
            // Skiko sets didOverflowWidth whenever multiParagraph wraps to Float.POSITIVE_INFINITY or constraint width under softWrap=false;
            // line0Right vs layout.size.width directly verifies glyphs fit within the allocated text box without horizontal clipping.
            assertTrue(
                layout.getLineRight(0) <= layout.size.width + 1.5f,
                "[$viewportLabel] Pill/header text '$hit' glyphs extended past measured width " +
                    "(size=${layout.size}, line0Right=${layout.getLineRight(0)}, constraints=${layout.layoutInput.constraints}).",
            )
            if (!isExpectingEllipsis) {
                assertFalse(
                    layout.isLineEllipsized(0),
                    "[$viewportLabel] Non-ellipsizing pill '$hit' was truncated with ellipsis " +
                        "(size=${layout.size}, maxIntrinsic=${layout.multiParagraph.maxIntrinsicWidth}, bounds=${node.boundsInRoot}).",
                )
                assertTrue(
                    layout.multiParagraph.maxIntrinsicWidth <= layout.size.width + 1.5f,
                    "[$viewportLabel] Non-ellipsizing pill '$hit' was compressed below intrinsic single-line width " +
                        "(size=${layout.size}, maxIntrinsic=${layout.multiParagraph.maxIntrinsicWidth}, constraints=${layout.layoutInput.constraints}).",
                )
                assertFalse(
                    layout.didOverflowHeight,
                    "[$viewportLabel] Non-ellipsizing pill '$hit' had didOverflowHeight=true " +
                        "(lineCount=${layout.lineCount}, size=${layout.size}, multiH=${layout.multiParagraph.height}, " +
                        "didOverflowW=${layout.didOverflowWidth}, line0Right=${layout.getLineRight(0)}, " +
                        "constraints=${layout.layoutInput.constraints}, bounds=${node.boundsInRoot}, card=$containerBounds).",
                )
            }
            if (containerBounds != null) {
                val b = node.boundsInRoot
                assertTrue(
                    b.left >= containerBounds.left - 1.5f &&
                        b.right <= containerBounds.right + 1.5f &&
                        b.top >= containerBounds.top - 1.5f &&
                        b.bottom <= containerBounds.bottom + 1.5f,
                    "[$viewportLabel] Text '$hit' ($b) overflowed parent card bounds ($containerBounds).",
                )
            }
        }
        assertTrue(
            matchedLabels.isNotEmpty(),
            "[$viewportLabel] Expected to find rendered labels from $labelsToVerify but found none.",
        )
    }

    private fun assertGridRowsHaveUniformHeights(
        cardNodes: List<SemanticsNode>,
        viewportLabel: String,
    ) {
        assertTrue(cardNodes.isNotEmpty(), "[$viewportLabel] No card nodes rendered in grid.")
        val rows = cardNodes.groupBy { (it.boundsInRoot.top / 4f).roundToInt() }
        rows.forEach { (rowKey, rowCards) ->
            val heights = rowCards.map { it.boundsInRoot.height }
            val maxH = heights.max()
            val minH = heights.min()
            assertTrue(
                abs(maxH - minH) <= 1.5f,
                "[$viewportLabel] Cards in grid row $rowKey have unequal heights ($heights), leaving blank gaps.",
            )
        }
    }

    private fun sampleAddons(): List<ManagedStremioAddon> = listOf(
        ManagedStremioAddon(
            manifestUrl = "https://example.invalid/alpha/manifest.json",
            name = "Alpha Catalogs",
            version = "3.0.14",
            description = "Official catalog metadata addon for films and shows.",
            providesStreams = false,
            providesSubtitles = false,
            providesMetadata = true,
            providesCatalogs = true,
            catalogsSummary = List(8) { "Catalog $it" },
            enabled = true,
        ),
        ManagedStremioAddon(
            manifestUrl = "https://example.invalid/beta/manifest.json",
            name = "Beta Streams",
            version = "1.0.7",
            description = "Stream resolver addon.",
            providesStreams = true,
            providesSubtitles = false,
            providesMetadata = false,
            providesCatalogs = true,
            catalogsSummary = listOf("Featured"),
            enabled = true,
        ),
        ManagedStremioAddon(
            manifestUrl = "https://example.invalid/gamma/manifest.json",
            name = "Gamma Bridge - Multi Provider Extended Metadata & Streams Bundle",
            version = "1.0.0",
            description = "Desktop provider bridge with extensive streaming, subtitles, metadata and catalog support.",
            providesStreams = true,
            providesSubtitles = true,
            providesMetadata = true,
            providesCatalogs = true,
            catalogsSummary = List(9) { "Feed $it" },
            isP2P = true,
            enabled = true,
        ),
        ManagedStremioAddon(
            manifestUrl = "https://example.invalid/delta/manifest.json",
            name = "Delta Player Bridge",
            version = "1.6.0",
            description = "Stream movies and series via configurable external sources.",
            providesStreams = true,
            providesSubtitles = true,
            providesMetadata = true,
            providesCatalogs = false,
            enabled = true,
        ),
    )

    @Test
    fun `addon grid cards keep single-line pills and equal row heights across tight and wide panes`() = runComposeUiTest {
        val addons = sampleAddons()
        val widths = listOf(640.dp, 920.dp, 1180.dp, 1440.dp)

        widths.forEach { viewportWidth ->
            setContent {
                MaterialTheme {
                    Box(modifier = Modifier.size(viewportWidth, 760.dp)) {
                        ExtensionAdaptiveGrid(minColumnWidth = 420.dp) {
                            itemsIndexed(addons, key = { _, it -> it.manifestUrl }) { idx, addon ->
                                AddonItemCard(
                                    addon = addon,
                                    isFirst = idx == 0,
                                    isLast = idx == addons.lastIndex,
                                    isCompactHeight = false,
                                    onToggleEnabled = {},
                                    onMoveUp = {},
                                    onMoveDown = {},
                                    onRefresh = {},
                                    onDelete = {},
                                    onInspect = {},
                                    modifier = Modifier.testTag("addon_card_$idx"),
                                )
                            }
                        }
                    }
                }
            }

            waitForIdle()

            val cardNodes = addons.indices.map { idx ->
                onNodeWithTag("addon_card_$idx").fetchSemanticsNode()
            }
            assertGridRowsHaveUniformHeights(cardNodes, "AddonGrid@$viewportWidth")

            val pillTexts = setOf(
                "v3.0.14",
                "v1.0.7",
                "v1.0.0",
                "v1.6.0",
                "Stremio",
                "Streams",
                "Subtitles",
                "Metadata",
                "8 Catalogs",
                "9 Catalogs",
                "P2P",
            )
            cardNodes.forEachIndexed { idx, card ->
                val textNodes = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .filter { n ->
                        val b = n.boundsInRoot
                        val c = card.boundsInRoot
                        b.width > 0f &&
                            b.left >= c.left - 2f &&
                            b.right <= c.right + 2f &&
                            b.top >= c.top - 2f &&
                            b.bottom <= c.bottom + 2f
                    }
                assertAllMatchingTextsSingleLineAndContained(
                    nodes = textNodes,
                    labelsToVerify = pillTexts,
                    containerBounds = card.boundsInRoot,
                    viewportLabel = "AddonCard[$idx]@$viewportWidth",
                )
            }
        }
    }

    @Test
    fun `extension cards keep badges single-line and never clip inside compact grid`() = runComposeUiTest {
        val viewWidths = listOf(680.dp, 1024.dp, 1360.dp)
        viewWidths.forEach { width ->
            setContent {
                MaterialTheme {
                    Box(modifier = Modifier.size(width, 600.dp)) {
                        ExtensionAdaptiveGrid(minColumnWidth = 340.dp) {
                            item {
                                ExtensionCard(
                                    name = "Ultra Long Extension Name That Would Crush Siblings If Unweighted",
                                    internalName = "org.example.ext.alpha",
                                    version = 12,
                                    versionText = "2.14.9",
                                    repoName = "Community Extension Repository",
                                    language = "en",
                                    tvTypes = listOf("Anime", "LiveStreams", "TorrentProvider"),
                                    iconUrl = null,
                                    isInstalled = true,
                                    installStatus = "Installed",
                                    isInstalling = false,
                                    onInstallClick = {},
                                    onUninstallClick = {},
                                    onRepoClick = {},
                                    description = "Multi-catalog source extension with long descriptive summary text.",
                                    hasUpdate = true,
                                    onUpdateClick = {},
                                    modifier = Modifier.testTag("ext_card_0"),
                                )
                            }
                            item {
                                ExtensionCard(
                                    name = "Compact Ext",
                                    internalName = "org.example.ext.beta",
                                    version = 1,
                                    repoName = "Main Repo",
                                    language = "en",
                                    tvTypes = listOf("Movie"),
                                    iconUrl = null,
                                    isInstalled = false,
                                    installStatus = "Not Installed",
                                    isInstalling = false,
                                    onInstallClick = {},
                                    onRepoClick = {},
                                    description = "Short summary.",
                                    modifier = Modifier.testTag("ext_card_1"),
                                )
                            }
                        }
                    }
                }
            }

            waitForIdle()

            val card0 = onNodeWithTag("ext_card_0").fetchSemanticsNode()
            val card1 = onNodeWithTag("ext_card_1").fetchSemanticsNode()
            assertGridRowsHaveUniformHeights(listOf(card0, card1), "ExtensionCardGrid@$width")

            val allTexts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
            assertAllMatchingTextsSingleLineAndContained(
                nodes = allTexts.filter { it.boundsInRoot.left <= card0.boundsInRoot.right + 2f },
                labelsToVerify = setOf("v2.14.9", "Anime", "LiveStreams", "⚡ TorrentProvider"),
                containerBounds = card0.boundsInRoot,
                viewportLabel = "ExtensionCard@$width",
            )
        }
    }

    @Test
    fun `repo directory and plugin update grids keep uniform row height and single-line badges`() = runComposeUiTest {
        val sampleUpdates = listOf(
            PluginUpdateRecord(
                pluginName = "Very Long Plugin Display Name Spanning Many Words",
                version = 42,
                iconUrl = null,
                timestamp = 1_700_000_000_000L,
            ),
            PluginUpdateRecord(
                pluginName = "Short",
                version = 3,
                iconUrl = null,
                timestamp = 1_700_000_000_000L,
            ),
        )

        setContent {
            MaterialTheme {
                Column(modifier = Modifier.size(640.dp, 720.dp).padding(8.dp)) {
                    ExtensionSectionHeader(
                        title = "Community Manifest Repositories Directory With Extra Title",
                        count = 24,
                        subtitle = "Manage installed repository indexes cleanly",
                    )
                    ExtensionSearchToolbar(
                        query = "bridge",
                        onQueryChange = {},
                        placeholder = "Search repositories...",
                        matchCount = 12,
                    )
                    ExtensionAdaptiveGrid(
                        minColumnWidth = 300.dp,
                        modifier = Modifier.weight(1f),
                    ) {
                        item {
                            RepoDirectoryCard(
                                name = "Long Community Plugin Repository Directory Name",
                                url = "https://example.invalid/repositories/community/repo.json",
                                itemCount = 148,
                                itemCountUnit = "extensions",
                                iconCandidates = emptyList(),
                                onInspect = {},
                                onCopyUrl = {},
                                onRemove = {},
                                modifier = Modifier.testTag("repo_card_0"),
                            )
                        }
                        item {
                            RepoDirectoryCard(
                                name = "Beta",
                                url = "https://example.invalid/beta.json",
                                itemCount = 4,
                                itemCountUnit = "extensions",
                                iconCandidates = emptyList(),
                                onInspect = {},
                                onCopyUrl = {},
                                onRemove = {},
                                modifier = Modifier.testTag("repo_card_1"),
                            )
                        }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    ) {
                        itemsIndexed(sampleUpdates) { idx, upd ->
                            PluginUpdateGridCard(
                                update = upd,
                                isLightMode = false,
                                modifier = Modifier.testTag("upd_card_$idx"),
                            )
                        }
                    }
                }
            }
        }

        waitForIdle()

        val repoCards = listOf(
            onNodeWithTag("repo_card_0").fetchSemanticsNode(),
            onNodeWithTag("repo_card_1").fetchSemanticsNode(),
        )
        assertGridRowsHaveUniformHeights(repoCards, "RepoDirectoryGrid@640dp")

        val updCards = listOf(
            onNodeWithTag("upd_card_0").fetchSemanticsNode(),
            onNodeWithTag("upd_card_1").fetchSemanticsNode(),
        )
        assertGridRowsHaveUniformHeights(updCards, "PluginUpdateGrid@640dp")

        val allTexts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
        assertAllMatchingTextsSingleLineAndContained(
            nodes = allTexts,
            labelsToVerify = setOf("24", "12 matches", "148 extensions", "Inspect catalog", "v42", "v3", "Installed"),
            viewportLabel = "RepoAndUpdates@640dp",
        )
    }

    @Test
    fun `shared DesktopTitleBadgeRow and DesktopChipFlowRow prevent vertical character wrap under extreme squeeze`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                Box(modifier = Modifier.size(220.dp, 200.dp)) {
                    Column {
                        DesktopTitleBadgeRow(
                            title = "Extremely Long Unbroken Provider Name That Should Ellipsize Gracefully",
                        ) {
                            DesktopBadgePill(
                                text = "v1.2.3",
                                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                contentColor = MaterialTheme.colorScheme.primary,
                            )
                            DesktopBadgePill(
                                text = "Stremio",
                                containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f),
                                contentColor = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        DesktopChipFlowRow(modifier = Modifier.fillMaxWidth()) {
                            listOf("Streams", "Subtitles", "Metadata", "12 Catalogs", "P2P").forEach { label ->
                                DesktopBadgePill(
                                    text = label,
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        waitForIdle()

        val allTexts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
        assertAllMatchingTextsSingleLineAndContained(
            nodes = allTexts,
            labelsToVerify = setOf("Extremely Long", "v1.2.3", "Stremio", "Streams", "Subtitles", "Metadata", "12 Catalogs", "P2P"),
            viewportLabel = "ExtremeSqueeze@220dp",
            allowHorizontalEllipsisFor = setOf("Extremely Long"),
        )
    }

    @Test
    fun `CrashRecoveryDialog action buttons remain single-line without vertical text squeeze`() {
        val prevDataDir = System.getProperty("cloudstream.data.dir")
        val prevDialogCount = com.lagradost.cloudstream3.desktop.ui.components.GlobalDialogState.activeDialogCount
        val tempDir = java.nio.file.Files.createTempDirectory("cs3-crash-dialog-ui-").toFile()
        try {
            System.setProperty("cloudstream.data.dir", tempDir.absolutePath)
            java.io.File(tempDir, ".session_active").writeText("999999999")
            com.lagradost.cloudstream3.desktop.init.CrashRecoveryManager.resetForTesting()
            com.lagradost.cloudstream3.desktop.init.CrashRecoveryManager.checkPreviousSession()
            assertTrue(com.lagradost.cloudstream3.desktop.init.CrashRecoveryManager.hasCrashDetected)

            runComposeUiTest {
                setContent {
                    MaterialTheme {
                        Box(modifier = Modifier.size(960.dp, 640.dp)) {
                            com.lagradost.cloudstream3.desktop.ui.components.CrashRecoveryDialog()
                        }
                    }
                }

                waitForIdle()

                val allTexts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
                assertAllMatchingTextsSingleLineAndContained(
                    nodes = allTexts,
                    labelsToVerify = setOf("Dismiss", "Backups", "Open Logs", "Copy Crash Report"),
                    viewportLabel = "CrashRecoveryDialog@960dp",
                )
            }
        } finally {
            com.lagradost.cloudstream3.desktop.init.CrashRecoveryManager.resetForTesting()
            com.lagradost.cloudstream3.desktop.ui.components.GlobalDialogState.activeDialogCount = prevDialogCount
            if (prevDataDir != null) {
                System.setProperty("cloudstream.data.dir", prevDataDir)
            } else {
                System.clearProperty("cloudstream.data.dir")
            }
            tempDir.deleteRecursively()
        }
    }
}
