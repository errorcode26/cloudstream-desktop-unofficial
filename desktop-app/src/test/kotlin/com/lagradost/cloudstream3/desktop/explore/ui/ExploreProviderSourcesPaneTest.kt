package com.lagradost.cloudstream3.desktop.explore.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.lagradost.cloudstream3.MovieSearchResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.explore.models.ExploreItem
import com.lagradost.cloudstream3.desktop.explore.models.ProviderMatch
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ExploreProviderSourcesPaneTest {
    private val item = ExploreItem("film", "movie", "The Example", null, releaseYear = "2006")

    @Test
    fun `exact title with compatible type and year is prioritized`() {
        assertEquals(PickerMatchGroup.EXACT, match("The Example", year = 2006).pickerMatchGroup(item))
        assertEquals(PickerMatchGroup.SAME_TITLE, match("THE EXAMPLE!", year = null).pickerMatchGroup(item))
        assertEquals(PickerMatchGroup.OTHER, match("The Example", year = 2024).pickerMatchGroup(item))
        assertEquals(PickerMatchGroup.OTHER, match("The Example: Returns").pickerMatchGroup(item))
        assertEquals(PickerMatchGroup.OTHER, match("The Example", type = TvType.Live).pickerMatchGroup(item))
    }

    @Test
    fun `a year immediately after the title disambiguates extension names`() {
        val current = match("The Example (2006) 1080p", year = null).copy(displayTitle = "The Example")
        val remake = match("The Example 2024", year = null)
        assertEquals(PickerMatchGroup.EXACT, current.pickerMatchGroup(item))
        assertEquals(PickerMatchGroup.OTHER, remake.pickerMatchGroup(item))
        assertEquals(
            PickerMatchGroup.SAME_TITLE,
            match("The Example 1080p 2024", year = null).copy(displayTitle = "The Example").pickerMatchGroup(item),
        )
    }

    @Test
    fun `streaming results are deduplicated and quality selection still opens the result`() = runComposeUiTest {
        val other = match("The Example: Returns")
        val exact = match("The Example", quality = "1080p")
        val results = mutableStateOf(listOf(other))
        val searching = mutableStateOf(true)
        var selected: ProviderMatch? = null
        setContent {
            MaterialTheme {
                ExploreProviderSourcesPane(
                    item = item,
                    matches = results.value,
                    isSearching = searching.value,
                    onDismissRequest = {},
                    onSelectMatch = { selected = it },
                    onNavigateToExtensions = null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        onNodeWithText("Other matches").assertExists()
        runOnIdle {
            results.value = listOf(other, exact, exact)
            searching.value = false
        }
        onNodeWithText("All (2)").assertExists()
        onNodeWithText("Exact matches").assertExists()
        onNodeWithText("1080p (1)").performClick()
        onNodeWithText("The Example: Returns").assertDoesNotExist()
        onNodeWithText("The Example").performClick()
        assertEquals(exact, selected)
    }

    @Suppress("DEPRECATION_ERROR")
    private fun match(
        title: String,
        year: Int? = 2006,
        type: TvType = TvType.Movie,
        quality: String? = null,
    ) = ProviderMatch(
        providerName = "Fixture extension",
        searchResponse = MovieSearchResponse(
            name = title,
            url = "https://fixture.invalid/" + title.replace(' ', '-'),
            apiName = "Fixture extension",
            type = type,
            year = year,
        ),
        displayTitle = title,
        qualityText = quality,
    )

    @Test
    fun `refresh is disabled during search and cooldown while the current rows stay openable`() = runComposeUiTest {
        val match = match("The Example")
        val searching = mutableStateOf(false)
        var refreshes = 0
        var opened = false
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                ExploreProviderSourcesPane(
                    item = item,
                    matches = listOf(match),
                    isSearching = searching.value,
                    onDismissRequest = {},
                    onSelectMatch = { opened = true },
                    onNavigateToExtensions = null,
                    onRefresh = {
                        refreshes++
                        searching.value = true
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        mainClock.advanceTimeBy(50)
        onNodeWithText("Refresh").assertIsEnabled().performClick()
        mainClock.advanceTimeBy(50)
        onNodeWithText("Searching…").assertIsNotEnabled()
        onNodeWithText("The Example").performClick()
        assertTrue(opened)
        searching.value = false
        mainClock.advanceTimeBy(50)
        onNodeWithText("Refresh").assertIsNotEnabled()
        mainClock.advanceTimeBy(4_100)
        onNodeWithText("Refresh").assertIsEnabled()
        assertEquals(1, refreshes)
    }
}
