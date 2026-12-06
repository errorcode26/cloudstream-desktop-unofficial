package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import kotlin.math.tanh

internal data class PanStepOutcome(
    val nextPan: Offset,
    val moved: Boolean,
)

internal data class WheelFlipState(
    val accumulatedDelta: Float = 0f,
    val lastEventMs: Long = 0L,
    val lastFlipMs: Long = 0L,
)

internal enum class WheelFlipDirection {
    NONE,
    NEXT,
    PREVIOUS,
}

internal data class WheelFlipOutcome(
    val nextState: WheelFlipState,
    val direction: WheelFlipDirection,
    val shouldConsume: Boolean,
)

internal enum class DragSwipeAction {
    NONE,
    STEP_LEFT,
    STEP_RIGHT,
}

internal object MangaReaderNavigationHelper {

    const val ZOOM_THRESHOLD = 1.02f
    const val WHEEL_RESET_IDLE_MS = 350L
    const val WHEEL_FLIP_COOLDOWN_MS = 110L
    const val WHEEL_FLIP_THRESHOLD = 0.65f
    const val DRAG_SWIPE_THRESHOLD_PX = 72f
    const val MAX_SWIPE_PREVIEW_PX = 68f
    private const val PAN_EPSILON_SQ = 1.5f

    /**
     * Exact half-overflow pan limits for a centered [graphicsLayer] scaled by [zoomScale].
     */
    fun computeMaxPanOffset(
        viewportWidthPx: Float,
        viewportHeightPx: Float,
        zoomScale: Float,
    ): Offset {
        if (zoomScale <= ZOOM_THRESHOLD || viewportWidthPx <= 0f || viewportHeightPx <= 0f) {
            return Offset.Zero
        }
        val extraX = ((viewportWidthPx * (zoomScale - 1f)) / 2f).coerceAtLeast(0f)
        val extraY = ((viewportHeightPx * (zoomScale - 1f)) / 2f).coerceAtLeast(0f)
        return Offset(extraX, extraY)
    }

    fun clampPanOffset(offset: Offset, maxPan: Offset): Offset {
        return Offset(
            x = offset.x.coerceIn(-maxPan.x, maxPan.x),
            y = offset.y.coerceIn(-maxPan.y, maxPan.y),
        )
    }

    /**
     * Adjusts [currentPan] so the content point under [focalPoint] stays visually anchored
     * as zoom transitions from [oldZoom] to [newZoom], clamped inside [viewportSize].
     */
    fun computeZoomAnchorPan(
        currentPan: Offset,
        oldZoom: Float,
        newZoom: Float,
        focalPoint: Offset,
        viewportSize: Size,
    ): Offset {
        val clampedNewZoom = newZoom.coerceIn(0.5f, 2.2f)
        val maxPan = computeMaxPanOffset(viewportSize.width, viewportSize.height, clampedNewZoom)
        if (maxPan == Offset.Zero || oldZoom <= 0f) return Offset.Zero

        val center = Offset(viewportSize.width / 2f, viewportSize.height / 2f)
        val fromCenter = focalPoint - center
        val unscaledPoint = (fromCenter - currentPan) / oldZoom
        val desiredPan = fromCenter - unscaledPoint * clampedNewZoom
        return clampPanOffset(desiredPan, maxPan)
    }

    /**
     * Applies [delta] to [currentPan] within [maxPan]; returns `moved = false` once hitting the boundary.
     */
    fun tryConsumePanStep(
        currentPan: Offset,
        maxPan: Offset,
        delta: Offset,
    ): PanStepOutcome {
        if (maxPan == Offset.Zero) {
            return PanStepOutcome(nextPan = Offset.Zero, moved = false)
        }
        val clamped = clampPanOffset(currentPan + delta, maxPan)
        val distSq = (clamped - currentPan).getDistanceSquared()
        return if (distSq > PAN_EPSILON_SQ) {
            PanStepOutcome(nextPan = clamped, moved = true)
        } else {
            PanStepOutcome(nextPan = currentPan, moved = false)
        }
    }

    /**
     * Accumulates wheel/trackpad deltas with idle decay, direction-reversal reset, and flip cooldown.
     */
    fun accumulateWheelFlip(
        state: WheelFlipState,
        rawDelta: Float,
        nowMs: Long,
        invertDirection: Boolean = false,
    ): WheelFlipOutcome {
        if (rawDelta == 0f) {
            return WheelFlipOutcome(state, WheelFlipDirection.NONE, shouldConsume = false)
        }
        val effectiveDelta = if (invertDirection) -rawDelta else rawDelta
        val expired = state.lastEventMs > 0L && (nowMs - state.lastEventMs) > WHEEL_RESET_IDLE_MS
        val reversed = state.accumulatedDelta != 0f && (state.accumulatedDelta * effectiveDelta < 0f)
        val baseAccum = if (expired || reversed) 0f else state.accumulatedDelta
        val nextAccum = baseAccum + effectiveDelta
        val cooldownElapsed = (nowMs - state.lastFlipMs) >= WHEEL_FLIP_COOLDOWN_MS

        return if (abs(nextAccum) >= WHEEL_FLIP_THRESHOLD && cooldownElapsed) {
            val dir = if (nextAccum > 0f) WheelFlipDirection.NEXT else WheelFlipDirection.PREVIOUS
            WheelFlipOutcome(
                nextState = WheelFlipState(
                    accumulatedDelta = 0f,
                    lastEventMs = nowMs,
                    lastFlipMs = nowMs,
                ),
                direction = dir,
                shouldConsume = true,
            )
        } else {
            WheelFlipOutcome(
                nextState = state.copy(
                    accumulatedDelta = nextAccum,
                    lastEventMs = nowMs,
                ),
                direction = WheelFlipDirection.NONE,
                shouldConsume = cooldownElapsed,
            )
        }
    }

    /**
     * Softly bounds unzoomed horizontal drag preview so swiping feels tangible without detached drift.
     */
    fun computeDampedSwipePreviewX(
        totalDragX: Float,
        maxPreviewPx: Float = MAX_SWIPE_PREVIEW_PX,
    ): Float {
        if (maxPreviewPx <= 0f || totalDragX == 0f) return 0f
        return maxPreviewPx * tanh((totalDragX * 0.45f) / maxPreviewPx)
    }

    /**
     * Resolves an unzoomed horizontal drag gesture into a spatial Left/Right page turn when horizontal
     * intent dominates and scrolling did not already consume the gesture.
     */
    fun resolveDragSwipeAction(
        totalDrag: Offset,
        thresholdPx: Float = DRAG_SWIPE_THRESHOLD_PX,
        canScrollX: Boolean = false,
        verticalTravelPx: Float = 0f,
    ): DragSwipeAction {
        if (canScrollX || verticalTravelPx > 24f) return DragSwipeAction.NONE
        val absX = abs(totalDrag.x)
        val absY = abs(totalDrag.y)
        if (absX < thresholdPx || absX <= absY * 1.35f) return DragSwipeAction.NONE
        return if (totalDrag.x < 0f) DragSwipeAction.STEP_RIGHT else DragSwipeAction.STEP_LEFT
    }
}

/**
 * Recognizes single-primary-button drag gestures in [PointerEventPass.Initial] once pointer travel
 * exceeds touch slop, preventing release taps or child button clicks without blocking normal clicks,
 * secondary/middle/side mouse buttons, or sibling scrollbars.
 */
internal fun Modifier.readerPrimaryMouseDrag(
    key1: Any?,
    key2: Any? = Unit,
    key3: Any? = Unit,
    enabled: Boolean = true,
    onDragStart: () -> Unit = {},
    onDragDelta: (step: Offset, totalDelta: Offset) -> Unit,
    onDragEnd: (totalDelta: Offset) -> Unit = {},
    onDragCancel: () -> Unit = {},
): Modifier = pointerInput(key1, key2, key3, enabled) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val initialButtons = currentEvent.buttons
        val cleanPrimaryPress = initialButtons.isPrimaryPressed &&
            !initialButtons.isSecondaryPressed &&
            !initialButtons.isTertiaryPressed &&
            !down.isConsumed
        if (!cleanPrimaryPress) return@awaitEachGesture

        val pointerId = down.id
        val startPosition = down.position
        var lastPosition = startPosition
        var totalDelta = Offset.Zero
        var dragStarted = false
        var finishedCleanly = false
        val slop = viewConfiguration.touchSlop

        try {
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val change = ev.changes.firstOrNull { it.id == pointerId } ?: break
                val chorded = ev.buttons.isSecondaryPressed || ev.buttons.isTertiaryPressed
                val normalRelease = !change.pressed || change.changedToUpIgnoreConsumed()
                val aborted = chorded || (!normalRelease && !ev.buttons.isPrimaryPressed)

                if (aborted) {
                    if (dragStarted) change.consume()
                    break
                }
                if (normalRelease) {
                    if (dragStarted) {
                        change.consume()
                        finishedCleanly = true
                        onDragEnd(totalDelta)
                    }
                    break
                }

                if (!dragStarted && change.isConsumed) {
                    break
                }

                val currentPos = change.position
                val step = currentPos - lastPosition
                lastPosition = currentPos
                totalDelta += step

                if (!dragStarted) {
                    if ((currentPos - startPosition).getDistance() > slop) {
                        dragStarted = true
                        onDragStart()
                        change.consume()
                        onDragDelta(totalDelta, totalDelta)
                    }
                } else if (step != Offset.Zero) {
                    change.consume()
                    onDragDelta(step, totalDelta)
                }
            }
        } finally {
            if (dragStarted && !finishedCleanly) {
                onDragCancel()
            }
        }
    }
}
