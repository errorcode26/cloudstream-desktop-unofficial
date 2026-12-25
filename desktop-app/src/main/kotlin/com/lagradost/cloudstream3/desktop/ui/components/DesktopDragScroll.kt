package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

private val DragScrollTouchSlop = 8.dp
private val DragScrollMinFlingVelocity = 50.dp
private val DragScrollMaxFlingVelocity = 8000.dp

private const val DragStopThresholdMs = 40L
private const val DragVelocityWindowMs = 100L
private const val DragDirectionJitterPx = 4f
private const val DragSampleCapacity = 32

private class DesktopDragVelocityEstimator(
    private val horizontal: Boolean,
) {
    private val velocityTracker = VelocityTracker()
    private val sampleStartTimes = LongArray(DragSampleCapacity)
    private val sampleEndTimes = LongArray(DragSampleCapacity)
    private val sampleAxisDeltas = FloatArray(DragSampleCapacity)
    private var sampleHead = 0
    private var sampleCount = 0
    private var lastEventTimeMs = 0L
    private var cumulativeAxisPos = 0f
    private var lastSignificantSign = 0f
    private var pendingOppositeDelta = 0f

    private fun toOffset(axisPos: Float): Offset =
        if (horizontal) Offset(axisPos, 0f) else Offset(0f, axisPos)

    private fun Velocity.toAxis(): Float = if (horizontal) x else y

    private fun clearSamples() {
        sampleHead = 0
        sampleCount = 0
    }

    private fun pushSample(startTimeMs: Long, endTimeMs: Long, axisDelta: Float) {
        if (sampleCount > 0) {
            val lastIdx = (sampleHead + sampleCount - 1) % DragSampleCapacity
            if (sampleEndTimes[lastIdx] == endTimeMs) {
                sampleAxisDeltas[lastIdx] += axisDelta
                return
            }
        }
        if (endTimeMs <= startTimeMs) return
        val insertIdx = if (sampleCount < DragSampleCapacity) {
            (sampleHead + sampleCount).also { sampleCount++ } % DragSampleCapacity
        } else {
            sampleHead.also { sampleHead = (sampleHead + 1) % DragSampleCapacity }
        }
        sampleStartTimes[insertIdx] = startTimeMs
        sampleEndTimes[insertIdx] = endTimeMs
        sampleAxisDeltas[insertIdx] = axisDelta
    }

    fun start(timeMs: Long) {
        velocityTracker.resetTracking()
        clearSamples()
        lastEventTimeMs = timeMs
        cumulativeAxisPos = 0f
        lastSignificantSign = 0f
        pendingOppositeDelta = 0f
        velocityTracker.addPosition(timeMs, Offset.Zero)
    }

    fun addDelta(timeMs: Long, axisDelta: Float) {
        if (axisDelta == 0f) return
        val dt = timeMs - lastEventTimeMs
        if (dt < 0L) return
        if (dt >= DragStopThresholdMs) {
            start(timeMs)
            lastSignificantSign = sign(axisDelta)
            cumulativeAxisPos = axisDelta
            velocityTracker.addPosition(timeMs, toOffset(cumulativeAxisPos))
            return
        }

        val deltaSign = sign(axisDelta)
        val acceptedDelta: Float
        if (lastSignificantSign != 0f && deltaSign != lastSignificantSign) {
            pendingOppositeDelta += axisDelta
            if (abs(pendingOppositeDelta) < DragDirectionJitterPx) {
                return
            }
            acceptedDelta = pendingOppositeDelta
            pendingOppositeDelta = 0f
            val prevTimeMs = lastEventTimeMs
            velocityTracker.resetTracking()
            clearSamples()
            lastSignificantSign = sign(acceptedDelta)
            velocityTracker.addPosition(prevTimeMs, Offset.Zero)
            cumulativeAxisPos = acceptedDelta
            velocityTracker.addPosition(timeMs, toOffset(cumulativeAxisPos))
            pushSample(prevTimeMs, timeMs, acceptedDelta)
            lastEventTimeMs = timeMs
            return
        } else {
            pendingOppositeDelta = 0f
            acceptedDelta = axisDelta
            if (abs(acceptedDelta) >= DragDirectionJitterPx || lastSignificantSign == 0f) {
                lastSignificantSign = deltaSign
            }
        }

        val prevTimeMs = lastEventTimeMs
        cumulativeAxisPos += acceptedDelta
        velocityTracker.addPosition(timeMs, toOffset(cumulativeAxisPos))
        pushSample(prevTimeMs, timeMs, acceptedDelta)
        lastEventTimeMs = timeMs
    }

    fun calculateAxisVelocity(
        releaseTimeMs: Long,
        minVelocityPx: Float,
        maxVelocityPx: Float,
    ): Float {
        if (releaseTimeMs - lastEventTimeMs >= DragStopThresholdMs) {
            return 0f
        }
        val windowStartCutoffMs = releaseTimeMs - DragVelocityWindowMs
        var totalDelta = 0f
        var windowFirstStartMs = Long.MAX_VALUE
        var windowLastEndMs = Long.MIN_VALUE
        var consistentDirection = true
        var expectedSign = 0f
        var qualifyingSamples = 0
        for (i in 0 until sampleCount) {
            val idx = (sampleHead + i) % DragSampleCapacity
            val endMs = sampleEndTimes[idx]
            if (endMs < windowStartCutoffMs) continue
            val delta = sampleAxisDeltas[idx]
            if (delta == 0f) continue
            val s = sign(delta)
            if (expectedSign == 0f) {
                expectedSign = s
            } else if (s != expectedSign) {
                consistentDirection = false
            }
            totalDelta += delta
            if (sampleStartTimes[idx] < windowFirstStartMs) {
                windowFirstStartMs = sampleStartTimes[idx]
            }
            if (endMs > windowLastEndMs) {
                windowLastEndMs = endMs
            }
            qualifyingSamples++
        }

        val lsqVelocity = velocityTracker.calculateVelocity(
            Velocity(maxVelocityPx, maxVelocityPx),
        ).toAxis()

        var rawVelocity = lsqVelocity
        if (qualifyingSamples > 0 && windowLastEndMs > windowFirstStartMs) {
            val windowAvgSpeed = (totalDelta * 1000f / (windowLastEndMs - windowFirstStartMs))
                .coerceIn(-maxVelocityPx, maxVelocityPx)
            if (
                consistentDirection &&
                windowAvgSpeed != 0f &&
                (rawVelocity == 0f || sign(rawVelocity) != sign(windowAvgSpeed))
            ) {
                rawVelocity = windowAvgSpeed
            }
        }
        return if (abs(rawVelocity) >= minVelocityPx) rawVelocity else 0f
    }
}

private val NoOpDragNestedScrollConnection = object : NestedScrollConnection {}

private sealed interface DesktopDragScrollEvent {
    data class Delta(val delta: Float) : DesktopDragScrollEvent
    data class Stop(val velocity: Velocity) : DesktopDragScrollEvent
}

/**
 * Enables primary-button mouse click-and-drag scrolling with inertial fling on any [ScrollableState].
 */
@Composable
fun Modifier.desktopDragScroll(
    state: ScrollableState,
    orientation: Orientation = Orientation.Horizontal,
): Modifier {
    val flingBehavior = ScrollableDefaults.flingBehavior()
    val nestedScrollDispatcher = remember { NestedScrollDispatcher() }
    val density = LocalDensity.current
    val horizontal = orientation == Orientation.Horizontal
    val direction = if (horizontal && LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else -1f
    val mobileTouchSlopPx = with(density) { DragScrollTouchSlop.toPx() }
    val minFlingVelocityFloorPx = with(density) { DragScrollMinFlingVelocity.toPx() }
    val maxFlingVelocityCapPx = with(density) { DragScrollMaxFlingVelocity.toPx() }

    return this
        .nestedScroll(NoOpDragNestedScrollConnection, nestedScrollDispatcher)
        .pointerInput(
            state,
            flingBehavior,
            direction,
            orientation,
            nestedScrollDispatcher,
            mobileTouchSlopPx,
            minFlingVelocityFloorPx,
            maxFlingVelocityCapPx,
        ) {
            fun toOffset(scalar: Float): Offset =
                if (horizontal) Offset(scalar, 0f) else Offset(0f, scalar)

            fun Offset.toAxis(): Float = if (horizontal) x else y

            fun toVelocity(scalar: Float): Velocity =
                if (horizontal) Velocity(scalar, 0f) else Velocity(0f, scalar)

            fun Velocity.toAxis(): Float = if (horizontal) x else y

            fun dispatchNestedScroll(
                scrollScope: ScrollScope,
                availableDelta: Float,
                source: NestedScrollSource,
            ): Offset {
                val available = toOffset(availableDelta)
                val preConsumed = nestedScrollDispatcher.dispatchPreScroll(available, source)
                val leftForSelf = available - preConsumed
                val selfDelta = leftForSelf.toAxis() * direction
                val selfConsumedScroll = if (selfDelta != 0f) scrollScope.scrollBy(selfDelta) else 0f
                val selfConsumed = toOffset(selfConsumedScroll * direction)
                val leftAfterSelf = leftForSelf - selfConsumed
                val postConsumed = nestedScrollDispatcher.dispatchPostScroll(
                    consumed = preConsumed + selfConsumed,
                    available = leftAfterSelf,
                    source = source,
                )
                return preConsumed + selfConsumed + postConsumed
            }

            suspend fun performNestedFling(availableVelocity: Velocity) {
                val preConsumed = nestedScrollDispatcher.dispatchPreFling(availableVelocity)
                val velocityLeft = availableVelocity - preConsumed
                val velocityLeftAxis = velocityLeft.toAxis()
                var remainingVelocity = velocityLeft
                if (abs(velocityLeftAxis) > 0f) {
                    val initialFlingSpeed = velocityLeftAxis * direction
                    var remainingFlingSpeed = initialFlingSpeed
                    state.scroll(MutatePriority.Default) {
                        val outerScope = this
                        val nestedScope = object : ScrollScope {
                            override fun scrollBy(pixels: Float): Float {
                                if (pixels == 0f) return 0f
                                val consumedOffset = dispatchNestedScroll(
                                    scrollScope = outerScope,
                                    availableDelta = pixels * direction,
                                    source = NestedScrollSource.SideEffect,
                                )
                                return consumedOffset.toAxis() * direction
                            }
                        }
                        remainingFlingSpeed = with(flingBehavior) {
                            nestedScope.performFling(initialFlingSpeed)
                        }
                    }
                    remainingVelocity = toVelocity(remainingFlingSpeed * direction)
                }
                val consumedVelocity = velocityLeft - remainingVelocity
                nestedScrollDispatcher.dispatchPostFling(
                    consumed = consumedVelocity,
                    available = remainingVelocity,
                )
            }

            coroutineScope {
                var activeScrollJob: Job? = null

                fun startDragSession(): Channel<DesktopDragScrollEvent> {
                    activeScrollJob?.cancel()
                    val channel = Channel<DesktopDragScrollEvent>(Channel.UNLIMITED)
                    activeScrollJob = launch(start = CoroutineStart.UNDISPATCHED) {
                        var stopEvent: DesktopDragScrollEvent.Stop? = null
                        try {
                            state.scroll(MutatePriority.UserInput) {
                                for (dragEvent in channel) {
                                    when (dragEvent) {
                                        is DesktopDragScrollEvent.Delta -> {
                                            dispatchNestedScroll(
                                                scrollScope = this,
                                                availableDelta = dragEvent.delta,
                                                source = NestedScrollSource.UserInput,
                                            )
                                        }
                                        is DesktopDragScrollEvent.Stop -> {
                                            stopEvent = dragEvent
                                            break
                                        }
                                    }
                                }
                            }
                        } finally {
                            channel.close()
                        }
                        val stop = stopEvent ?: return@launch
                        performNestedFling(stop.velocity)
                    }
                    return channel
                }

                awaitEachGesture {
                    val initialDown = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial,
                    )
                    if (
                        initialDown.isConsumed ||
                        initialDown.type != PointerType.Mouse ||
                        !currentEvent.buttons.isPrimaryPressed
                    ) {
                        return@awaitEachGesture
                    }

                    val slopPx = minOf(viewConfiguration.touchSlop, mobileTouchSlopPx)
                    val minFlingVelocityPx = maxOf(viewConfiguration.minimumFlingVelocity, minFlingVelocityFloorPx)
                    val maxFlingVelocityPx = minOf(viewConfiguration.maximumFlingVelocity, maxFlingVelocityCapPx)
                        .coerceAtLeast(1f)

                    val caughtActiveScroll = activeScrollJob?.isActive == true || state.isScrollInProgress
                    val down: PointerInputChange
                    var dragging = false
                    var dragChannel: Channel<DesktopDragScrollEvent>? = null

                    if (caughtActiveScroll) {
                        activeScrollJob?.cancel()
                        activeScrollJob = null
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            state.stopScroll(MutatePriority.UserInput)
                        }
                        initialDown.consume()
                        down = initialDown
                        dragging = true
                        val mainDownEvent = awaitPointerEvent(pass = PointerEventPass.Main)
                        val mainDown = mainDownEvent.changes.firstOrNull { it.id == initialDown.id }
                        if (mainDown == null || !mainDown.pressed) {
                            return@awaitEachGesture
                        }
                    } else {
                        // Track down on Initial/Main without aborting when a clickable child consumes down on Main;
                        // children leave move events unconsumed unless they own a drag (e.g., sliders, scrollbars).
                        val mainDownEvent = awaitPointerEvent(pass = PointerEventPass.Main)
                        val mainDown = mainDownEvent.changes.firstOrNull { it.id == initialDown.id }
                            ?: return@awaitEachGesture
                        if (!mainDown.pressed) {
                            return@awaitEachGesture
                        }
                        down = mainDown
                    }

                    val velocityEstimator = DesktopDragVelocityEstimator(horizontal).apply {
                        start(down.uptimeMillis)
                    }
                    var totalDx = 0f
                    var totalDy = 0f
                    var stopDispatched = false

                    try {
                        while (true) {
                            // Once dragging starts, intercept on Initial so release cannot trigger a child click
                            // even if the scrolled container moved the child with the cursor.
                            val pass = if (dragging) PointerEventPass.Initial else PointerEventPass.Main
                            val event = awaitPointerEvent(pass = pass)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            val released = !change.pressed || !event.buttons.isPrimaryPressed

                            if (released) {
                                if (dragging) {
                                    change.consume()
                                    val axisVelocity = velocityEstimator.calculateAxisVelocity(
                                        releaseTimeMs = change.uptimeMillis,
                                        minVelocityPx = minFlingVelocityPx,
                                        maxVelocityPx = maxFlingVelocityPx,
                                    )
                                    dragChannel?.let { channel ->
                                        stopDispatched = true
                                        channel.trySend(DesktopDragScrollEvent.Stop(toVelocity(axisVelocity)))
                                    }
                                }
                                break
                            }

                            val delta = change.position - change.previousPosition
                            val axisDelta = if (horizontal) delta.x else delta.y
                            velocityEstimator.addDelta(change.uptimeMillis, axisDelta)
                            if (!dragging) {
                                totalDx += delta.x
                                totalDy += delta.y
                                val totalAlong = if (horizontal) totalDx else totalDy
                                val alongAxis = abs(totalAlong)
                                val acrossAxis = abs(if (horizontal) totalDy else totalDx)
                                when {
                                    acrossAxis >= slopPx && acrossAxis > alongAxis -> break
                                    alongAxis >= slopPx && alongAxis >= acrossAxis -> {
                                        dragging = true
                                        val postSlopDelta = totalAlong - sign(totalAlong) * slopPx
                                        val channel = startDragSession()
                                        dragChannel = channel
                                        if (postSlopDelta != 0f) {
                                            channel.trySend(DesktopDragScrollEvent.Delta(postSlopDelta))
                                        }
                                        change.consume()
                                    }
                                    else -> continue
                                }
                            } else {
                                if (axisDelta != 0f) {
                                    val channel = dragChannel ?: startDragSession().also { dragChannel = it }
                                    channel.trySend(DesktopDragScrollEvent.Delta(axisDelta))
                                }
                                change.consume()
                            }
                        }
                    } finally {
                        val channel = dragChannel
                        if (channel != null && !stopDispatched) {
                            channel.trySend(DesktopDragScrollEvent.Stop(Velocity.Zero))
                            channel.close()
                        }
                    }
                }
            }
        }
}

private val ZeroScrollPadding = PaddingValues()

/**
 * Allows a horizontal scroller to rest aligned to [horizontalPadding] while sliding smoothly
 * through those edge insets during scroll.
 */
fun Modifier.horizontalScrollBleed(horizontalPadding: Dp): Modifier =
    horizontalScrollBleed(PaddingValues(horizontal = horizontalPadding.coerceAtLeast(0.dp)))

fun Modifier.horizontalScrollBleed(padding: PaddingValues): Modifier {
    if (padding == ZeroScrollPadding) return this

    return layout { measurable, constraints ->
        val leftPx = padding.calculateLeftPadding(layoutDirection).roundToPx()
        val rightPx = padding.calculateRightPadding(layoutDirection).roundToPx()
        if (!constraints.hasBoundedWidth || leftPx + rightPx == 0) {
            val placeable = measurable.measure(constraints)
            return@layout layout(placeable.width, placeable.height) {
                placeable.place(0, 0)
            }
        }

        val visibleWidth = constraints.maxWidth
        val expandedWidth = visibleWidth + leftPx + rightPx
        val expandedConstraints = Constraints(
            minWidth = expandedWidth,
            maxWidth = expandedWidth,
            minHeight = constraints.minHeight,
            maxHeight = constraints.maxHeight,
        )
        val placeable = measurable.measure(expandedConstraints)

        layout(visibleWidth, placeable.height) {
            placeable.place(-leftPx, 0)
        }
    }
}
