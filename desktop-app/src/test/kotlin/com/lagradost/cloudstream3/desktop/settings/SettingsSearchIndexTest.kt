package com.lagradost.cloudstream3.desktop.settings

import com.lagradost.cloudstream3.desktop.ui.screens.settings.BOTTOM_NAV_ITEMS
import com.lagradost.cloudstream3.desktop.ui.screens.settings.LeafTab
import com.lagradost.cloudstream3.desktop.ui.screens.settings.MAIN_NAV_ITEMS
import com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSearchIndex
import com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSubScreen
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SettingsSearchIndexTest {

    @Test
    fun `every search entry resolves to a canonical sidebar tab`() {
        val visibleSidebarTabs = (MAIN_NAV_ITEMS + BOTTOM_NAV_ITEMS).toSet()

        SettingsSearchIndex.searchIndex.forEach { entry ->
            assertTrue(
                entry.tab in visibleSidebarTabs,
                "Search entry '${entry.title}' points to non-sidebar tab ${entry.tab}; route to parent MAIN_NAV_ITEMS/BOTTOM_NAV_ITEMS + subScreen.",
            )
            assertTrue(entry.keywords.isNotEmpty(), "Search entry '${entry.title}' must declare keywords.")
            assertTrue(entry.uiLabel.isNotBlank(), "Search entry '${entry.title}' must declare a non-blank uiLabel.")
        }
    }

    @Test
    fun `appearance and player subscreen settings declare direct subScreen destinations`() {
        val appearanceTitles = setOf(
            "Navigation Dock Style",
            "Accent Color",
            "App Typography & Font",
            "Ambient Glow",
            "Provider Badges on Cards",
            "Enable Hero Slider",
            "Details Page Sections & Layout",
            "Details Current & End Time Badges",
            "Poster Studio",
        )
        appearanceTitles.forEach { title ->
            val entry = SettingsSearchIndex.searchIndex.firstOrNull { it.title == title }
            assertNotNull(entry, "Expected Appearance search entry '$title'")
            assertNotNull(entry.subScreen, "Appearance entry '$title' must specify a subScreen")
        }

        val playerSubScreenTitles = setOf(
            "Hardware Decoding",
            "Graphics Rendering API",
            "Video Output Driver",
            "Smooth Video / Interpolation",
            "Ambient Mode (Blurred Borders)",
            "HDR Tone-Mapping Curve",
            "Stream & Quality Priorities",
            "Auto-Play Streams",
            "Auto Play Timeout",
            "Intro & Outro Skipping",
            "Volume Normalization",
            "Enable Subtitles by Default",
            "Download Buttons",
            "Keyboard Shortcuts Reference",
        )
        playerSubScreenTitles.forEach { title ->
            val entry = SettingsSearchIndex.searchIndex.firstOrNull { it.title == title }
            assertNotNull(entry, "Expected Player search entry '$title'")
            assertNotNull(entry.subScreen, "Player entry '$title' must specify a subScreen")
        }
    }

    @Test
    fun `playback subscreen routing matches expected SettingsSubScreen targets`() {
        val byTitle = SettingsSearchIndex.searchIndex.associateBy { it.title }
        assertTrue(byTitle["Lock Unreleased Episodes"]?.subScreen == SettingsSubScreen.PLAYER_AUTOPLAY_SKIP)
        assertTrue(byTitle["Anti-Spoiler Mode"]?.subScreen == SettingsSubScreen.PLAYER_AUTOPLAY_SKIP)
        assertTrue(byTitle["Volume Normalization"]?.subScreen == SettingsSubScreen.PLAYER_AUDIO_EQ)
        assertTrue(byTitle["Download Storage Location"]?.subScreen == SettingsSubScreen.PLAYER_DOWNLOADS)
        assertTrue(byTitle["Stream & Quality Priorities"]?.subScreen == SettingsSubScreen.STREAM_PRIORITIES)
        assertTrue(byTitle["Enable Subtitles by Default"]?.subScreen == SettingsSubScreen.SUBTITLES)

        assertFalse(byTitle.containsKey("Open Local File"))
        assertFalse(byTitle.containsKey("Open Network Stream"))
    }
}
