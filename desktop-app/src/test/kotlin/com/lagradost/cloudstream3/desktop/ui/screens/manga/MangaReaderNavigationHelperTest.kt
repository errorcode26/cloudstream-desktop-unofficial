package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MangaReaderNavigationHelperTest {

    @Test
    fun `computeMaxPanOffset scales exact overflow without artificial minimum bounds`() {
        assertEquals(Offset.Zero, MangaReaderNavigationHelper.computeMaxPanOffset(1200f, 800f, 1.0f))
        assertEquals(Offset.Zero, MangaReaderNavigationHelper.computeMaxPanOffset(1200f, 800f, 1.02f))
        assertEquals(Offset.Zero, MangaReaderNavigationHelper.computeMaxPanOffset(0f, 800f, 1.5f))

        // At 1.1x zoom on a 1000x800 stage, overflow per side is 50px horizontal and 40px vertical (not 240px)
        val slightZoomPan = MangaReaderNavigationHelper.computeMaxPanOffset(1000f, 800f, 1.1f)
        assertEquals(50f, slightZoomPan.x, 0.01f)
        assertEquals(40f, slightZoomPan.y, 0.01f)

        val doubleZoomPan = MangaReaderNavigationHelper.computeMaxPanOffset(1280f, 720f, 2.0f)
        assertEquals(640f, doubleZoomPan.x, 0.01f)
        assertEquals(360f, doubleZoomPan.y, 0.01f)
    }

    @Test
    fun `computeZoomAnchorPan keeps cursor point visually anchored across zoom changes`() {
        val viewport = Size(1000f, 800f)
        val focal = Offset(800f, 200f) // Top-right quadrant: (+300, -200) from center

        val panAtTwoX = MangaReaderNavigationHelper.computeZoomAnchorPan(
            currentPan = Offset.Zero,
            oldZoom = 1.0f,
            newZoom = 2.0f,
            focalPoint = focal,
            viewportSize = viewport,
        )

        // Verify world point under focal stays identical: (focal - center - pan) / zoom
        val center = Offset(500f, 400f)
        val beforeUnscaled = (focal - center - Offset.Zero) / 1.0f
        val afterUnscaled = (focal - center - panAtTwoX) / 2.0f
        assertEquals(beforeUnscaled.x, afterUnscaled.x, 0.5f)
        assertEquals(beforeUnscaled.y, afterUnscaled.y, 0.5f)

        // Resetting back to 1.0x clears pan back to center
        val resetPan = MangaReaderNavigationHelper.computeZoomAnchorPan(
            currentPan = panAtTwoX,
            oldZoom = 2.0f,
            newZoom = 1.0f,
            focalPoint = focal,
            viewportSize = viewport,
        )
        assertEquals(Offset.Zero, resetPan)
    }

    @Test
    fun `tryConsumePanStep consumes steps until boundary then yields page turn`() {
        val maxPan = Offset(200f, 150f)

        // First pan right moves inward within bounds
        val first = MangaReaderNavigationHelper.tryConsumePanStep(
            currentPan = Offset.Zero,
            maxPan = maxPan,
            delta = Offset(-120f, 0f),
        )
        assertTrue(first.moved)
        assertEquals(-120f, first.nextPan.x, 0.01f)

        // Second pan right clamps cleanly to the -200f boundary and still counts as moved
        val second = MangaReaderNavigationHelper.tryConsumePanStep(
            currentPan = first.nextPan,
            maxPan = maxPan,
            delta = Offset(-120f, 0f),
        )
        assertTrue(second.moved)
        assertEquals(-200f, second.nextPan.x, 0.01f)

        // Further press past the boundary does not move pan, letting reader flip page
        val atBoundary = MangaReaderNavigationHelper.tryConsumePanStep(
            currentPan = second.nextPan,
            maxPan = maxPan,
            delta = Offset(-120f, 0f),
        )
        assertFalse(atBoundary.moved)
        assertEquals(-200f, atBoundary.nextPan.x, 0.01f)
    }

    @Test
    fun `accumulateWheelFlip handles idle decay direction reversal cooldown and RTL`() {
        var state = WheelFlipState()

        // Sub-threshold delta accumulates without flipping yet
        val step1 = MangaReaderNavigationHelper.accumulateWheelFlip(state, rawDelta = 0.4f, nowMs = 1000L)
        state = step1.nextState
        assertEquals(WheelFlipDirection.NONE, step1.direction)
        assertTrue(step1.shouldConsume)

        // Crossing threshold triggers NEXT and sets cooldown
        val step2 = MangaReaderNavigationHelper.accumulateWheelFlip(state, rawDelta = 0.4f, nowMs = 1040L)
        state = step2.nextState
        assertEquals(WheelFlipDirection.NEXT, step2.direction)
        assertEquals(0f, state.accumulatedDelta, 0.001f)

        // Immediate tick within cooldown period does not double-flip
        val tooSoon = MangaReaderNavigationHelper.accumulateWheelFlip(state, rawDelta = 1.0f, nowMs = 1090L)
        assertEquals(WheelFlipDirection.NONE, tooSoon.direction)
        assertFalse(tooSoon.shouldConsume)

        // Stale accumulator older than WHEEL_RESET_IDLE_MS resets before applying new notch
        val staleState = WheelFlipState(accumulatedDelta = 0.55f, lastEventMs = 1000L, lastFlipMs = 500L)
        val afterIdle = MangaReaderNavigationHelper.accumulateWheelFlip(staleState, rawDelta = 0.25f, nowMs = 1500L)
        assertEquals(WheelFlipDirection.NONE, afterIdle.direction)
        assertEquals(0.25f, afterIdle.nextState.accumulatedDelta, 0.001f)

        // Opposite direction resets positive residue rather than muting first reverse notch
        val reversal = MangaReaderNavigationHelper.accumulateWheelFlip(
            state = afterIdle.nextState,
            rawDelta = -0.35f,
            nowMs = 1550L,
        )
        assertEquals(-0.35f, reversal.nextState.accumulatedDelta, 0.001f)

        // RTL horizontal wheel inversion turns positive right-scroll into PREVIOUS page
        val rtlRight = MangaReaderNavigationHelper.accumulateWheelFlip(
            state = WheelFlipState(),
            rawDelta = 1.0f,
            nowMs = 2000L,
            invertDirection = true,
        )
        assertEquals(WheelFlipDirection.PREVIOUS, rtlRight.direction)
    }

    @Test
    fun `resolveDragSwipeAction and computeDampedSwipePreviewX guard scroll axes and thresholds`() {
        // Dragging past threshold horizontally without vertical scroll turns page cleanly
        assertEquals(
            DragSwipeAction.STEP_RIGHT,
            MangaReaderNavigationHelper.resolveDragSwipeAction(
                totalDrag = Offset(-120f, 10f),
                thresholdPx = 72f,
                canScrollX = false,
                verticalTravelPx = 0f,
            ),
        )
        assertEquals(
            DragSwipeAction.STEP_LEFT,
            MangaReaderNavigationHelper.resolveDragSwipeAction(
                totalDrag = Offset(120f, -15f),
                thresholdPx = 72f,
                canScrollX = false,
                verticalTravelPx = 0f,
            ),
        )

        // Small jitter below threshold never flips pages
        assertEquals(
            DragSwipeAction.NONE,
            MangaReaderNavigationHelper.resolveDragSwipeAction(Offset(-40f, 0f), thresholdPx = 72f),
        )

        // Vertical or diagonal drag does not accidentally flip pages
        assertEquals(
            DragSwipeAction.NONE,
            MangaReaderNavigationHelper.resolveDragSwipeAction(Offset(-90f, 90f), thresholdPx = 72f),
        )

        // Horizontally scrollable content or active vertical scroll suppresses page-turn swipe
        assertEquals(
            DragSwipeAction.NONE,
            MangaReaderNavigationHelper.resolveDragSwipeAction(Offset(-150f, 0f), thresholdPx = 72f, canScrollX = true),
        )
        assertEquals(
            DragSwipeAction.NONE,
            MangaReaderNavigationHelper.resolveDragSwipeAction(Offset(-150f, 0f), thresholdPx = 72f, verticalTravelPx = 40f),
        )

        // Damped preview stays strictly bounded inside maxPreviewPx
        val extremeNegative = MangaReaderNavigationHelper.computeDampedSwipePreviewX(-1000f, maxPreviewPx = 68f)
        val extremePositive = MangaReaderNavigationHelper.computeDampedSwipePreviewX(1000f, maxPreviewPx = 68f)
        assertTrue(extremeNegative < 0f && extremeNegative >= -68f)
        assertTrue(extremePositive > 0f && extremePositive <= 68f)
    }
}
