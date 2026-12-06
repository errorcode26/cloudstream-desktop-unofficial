package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class MangaReaderDragTest {

    @Test
    fun `webtoon primary mouse drag scrolls vertically and horizontally without firing tap or child clicks`() = runComposeUiTest {
        lateinit var listState: androidx.compose.foundation.lazy.LazyListState
        lateinit var hScrollState: androidx.compose.foundation.ScrollState
        var tapCount = 0
        var buttonClickCount = 0

        setContent {
            listState = rememberLazyListState()
            hScrollState = rememberScrollState()
            Box(
                modifier = Modifier
                    .size(400.dp, 400.dp)
                    .horizontalScroll(hScrollState)
                    .readerPrimaryMouseDrag(
                        key1 = Unit,
                        onDragDelta = { step, _ ->
                            if (step.y != 0f) {
                                listState.dispatchRawDelta(-step.y)
                            }
                            if (step.x != 0f && (hScrollState.canScrollForward || hScrollState.canScrollBackward)) {
                                hScrollState.dispatchRawDelta(-step.x)
                            }
                        },
                    )
                    .testTag("webtoonStage"),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .width(800.dp)
                        .height(400.dp)
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { tapCount++ })
                        },
                ) {
                    items(12) { idx ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clickable { buttonClickCount++ },
                        ) {
                            Text("Panel $idx")
                        }
                    }
                }
            }
        }

        waitForIdle()
        assertEquals(0, listState.firstVisibleItemIndex)

        // Vertical drag down-to-up scrolls forward and must not trigger child click or stage tap
        onNodeWithTag("webtoonStage").performMouseInput {
            moveTo(Offset(200f, 300f))
            press(MouseButton.Primary)
            moveBy(Offset(0f, -120f))
            moveBy(Offset(0f, -120f))
            release(MouseButton.Primary)
        }
        waitForIdle()
        assertTrue(
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0,
            "Expected Webtoon LazyColumn to scroll on left-mouse drag",
        )
        assertEquals(0, tapCount)
        assertEquals(0, buttonClickCount)

        // Horizontal drag scrolls wider webtoon content sideways
        onNodeWithTag("webtoonStage").performMouseInput {
            moveTo(Offset(320f, 200f))
            press(MouseButton.Primary)
            moveBy(Offset(-180f, 0f))
            release(MouseButton.Primary)
        }
        waitForIdle()
        assertTrue(hScrollState.value > 0, "Expected zoomed Webtoon horizontalScroll to move on drag")
        assertEquals(0, tapCount)

        // Secondary mouse drag jitter must never scroll or count as primary drag
        val vBeforeIdx = listState.firstVisibleItemIndex
        val vBeforeOff = listState.firstVisibleItemScrollOffset
        onNodeWithTag("webtoonStage").performMouseInput {
            moveTo(Offset(200f, 200f))
            press(MouseButton.Secondary)
            moveBy(Offset(0f, -80f))
            release(MouseButton.Secondary)
        }
        waitForIdle()
        assertEquals(vBeforeIdx, listState.firstVisibleItemIndex)
        assertEquals(vBeforeOff, listState.firstVisibleItemScrollOffset)

        // Clean primary click (no drag) still activates child click cleanly
        onNodeWithTag("webtoonStage").performMouseInput {
            moveTo(Offset(100f, 100f))
            press(MouseButton.Primary)
            release(MouseButton.Primary)
        }
        waitForIdle()
        assertEquals(1, buttonClickCount)
    }

    @Test
    fun `paged overlay handles vertical scroll drag without false swipe or tap and horizontal swipe when unscrollable`() = runComposeUiTest {
        lateinit var vScroll: androidx.compose.foundation.ScrollState
        var tapCount = 0
        val swipeActions = mutableListOf<DragSwipeAction>()

        setContent {
            vScroll = rememberScrollState()
            var verticalTravel = 0f
            Box(modifier = Modifier.size(400.dp, 400.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(vScroll),
                ) {
                    Box(modifier = Modifier.fillMaxWidth().height(900.dp))
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .readerPrimaryMouseDrag(
                            key1 = Unit,
                            onDragStart = { verticalTravel = 0f },
                            onDragDelta = { step, total ->
                                val canScrollY = vScroll.maxValue > 0
                                val swipeIntentOnly = kotlin.math.abs(total.x) > kotlin.math.abs(total.y) * 1.35f &&
                                    verticalTravel <= 24f
                                if (!swipeIntentOnly && canScrollY && step.y != 0f) {
                                    val before = vScroll.value
                                    vScroll.dispatchRawDelta(-step.y)
                                    verticalTravel += kotlin.math.abs(vScroll.value - before).toFloat()
                                }
                            },
                            onDragEnd = { total ->
                                val action = MangaReaderNavigationHelper.resolveDragSwipeAction(
                                    totalDrag = total,
                                    thresholdPx = 72f,
                                    canScrollX = false,
                                    verticalTravelPx = verticalTravel,
                                )
                                if (action != DragSwipeAction.NONE) {
                                    swipeActions += action
                                }
                                verticalTravel = 0f
                            },
                        )
                        .testTag("pagedOverlay"),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTapGestures(onTap = { tapCount++ })
                            },
                    )
                }
            }
        }

        waitForIdle()
        assertEquals(0, vScroll.value)

        // Vertical drag scrolls vertically without flipping pages or triggering tap
        onNodeWithTag("pagedOverlay").performMouseInput {
            moveTo(Offset(200f, 320f))
            press(MouseButton.Primary)
            moveBy(Offset(15f, -150f))
            release(MouseButton.Primary)
        }
        waitForIdle()
        assertTrue(vScroll.value > 50, "Expected verticalScroll to advance on vertical mouse drag")
        assertTrue(swipeActions.isEmpty())
        assertEquals(0, tapCount)

        // Horizontal swipe past threshold triggers directional turn without toggling HUD tap
        onNodeWithTag("pagedOverlay").performMouseInput {
            moveTo(Offset(320f, 200f))
            press(MouseButton.Primary)
            moveBy(Offset(-140f, 5f))
            release(MouseButton.Primary)
        }
        waitForIdle()
        assertEquals(listOf(DragSwipeAction.STEP_RIGHT), swipeActions)
        assertEquals(0, tapCount)
    }
}
