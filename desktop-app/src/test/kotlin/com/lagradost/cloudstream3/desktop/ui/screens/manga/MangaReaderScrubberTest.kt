package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class MangaReaderScrubberTest {

    @Test
    fun `resolveScrubberThumbCenterX and resolveScrubPageIndex stay symmetric for LTR and RTL`() {
        val widthPx = 414f
        val insetPx = 7f

        // LTR: page 0 at left inset, middle at midpoint, last at right inset
        assertEquals(7f, resolveScrubberThumbCenterX(0, 11, widthPx, insetPx, isRtl = false), 0.01f)
        assertEquals(207f, resolveScrubberThumbCenterX(5, 11, widthPx, insetPx, isRtl = false), 0.01f)
        assertEquals(407f, resolveScrubberThumbCenterX(10, 11, widthPx, insetPx, isRtl = false), 0.01f)

        assertEquals(0, resolveScrubPageIndex(0f, 11, widthPx, insetPx, isRtl = false))
        assertEquals(5, resolveScrubPageIndex(207f, 11, widthPx, insetPx, isRtl = false))
        assertEquals(10, resolveScrubPageIndex(414f, 11, widthPx, insetPx, isRtl = false))

        // RTL: page 0 starts at right inset, last page at left inset
        assertEquals(407f, resolveScrubberThumbCenterX(0, 11, widthPx, insetPx, isRtl = true), 0.01f)
        assertEquals(207f, resolveScrubberThumbCenterX(5, 11, widthPx, insetPx, isRtl = true), 0.01f)
        assertEquals(7f, resolveScrubberThumbCenterX(10, 11, widthPx, insetPx, isRtl = true), 0.01f)

        assertEquals(10, resolveScrubPageIndex(7f, 11, widthPx, insetPx, isRtl = true))
        assertEquals(5, resolveScrubPageIndex(207f, 11, widthPx, insetPx, isRtl = true))
        assertEquals(0, resolveScrubPageIndex(407f, 11, widthPx, insetPx, isRtl = true))
    }

    @Test
    fun `ReaderPageScrubber seeks to midpoint page and commits on pointer tap`() = runComposeUiTest {
        var previewPage: Int? = null
        var committed = false

        setContent {
            ReaderPageScrubber(
                currentPage = 0,
                pageCount = 11,
                isDragging = false,
                isRtl = false,
                onValueChange = { previewPage = it },
                onValueChangeFinished = { committed = true },
                modifier = Modifier.width(360.dp).testTag("scrubber"),
            )
        }

        onNodeWithTag("scrubber").performTouchInput { click(center) }
        assertEquals(5, previewPage)
        assertTrue(committed)
    }

    @Test
    fun `ReaderPageScrubber supports mouse wheel and focused keyboard page stepping`() = runComposeUiTest {
        val selectedPages = mutableListOf<Int>()
        val scrubberFocus = FocusRequester()

        setContent {
            ReaderPageScrubber(
                currentPage = 4,
                pageCount = 11,
                isDragging = false,
                isRtl = false,
                onValueChange = {},
                onValueChangeFinished = {},
                onDirectPageSelect = { selectedPages += it },
                modifier = Modifier
                    .width(360.dp)
                    .focusRequester(scrubberFocus)
                    .testTag("scrubber"),
            )
        }

        // Scroll down over the scrubber steps forward one page
        onNodeWithTag("scrubber").performMouseInput {
            moveTo(center)
            scroll(1f)
        }
        assertEquals(listOf(5), selectedPages)

        // Focused keyboard ArrowLeft / ArrowRight / End jump cleanly
        runOnUiThread { scrubberFocus.requestFocus() }
        waitForIdle()
        onNodeWithTag("scrubber").performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionLeft)
            pressKey(Key.MoveEnd)
        }
        // State stays at currentPage=4 in static fixture so each key steps relative to 4, then End jumps to 10
        assertEquals(listOf(5, 5, 3, 10), selectedPages)
    }
}
