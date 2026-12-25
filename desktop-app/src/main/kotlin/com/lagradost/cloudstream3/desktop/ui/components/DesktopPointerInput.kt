package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.tooling.ComposeToolingApi
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import com.lagradost.common.platform.PlatformPaths
import java.awt.AWTEvent
import java.awt.Component
import java.awt.Cursor
import java.awt.EventQueue
import java.awt.GraphicsEnvironment
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.WindowEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Dynamically applies a hand cursor whenever the mouse rests over any enabled clickable node
 * in [window], consulting the Compose semantics tree without walking it during wheel bursts.
 */
@Composable
fun DesktopHandCursorEffect(window: ComposeWindow) {
    DisposableEffect(window) {
        if (GraphicsEnvironment.isHeadless()) {
            return@DisposableEffect onDispose {}
        }
        val controller = HandCursorController(window)
        runCatching {
            Toolkit.getDefaultToolkit().addAWTEventListener(controller, HAND_CURSOR_EVENT_MASK)
        }
        onDispose {
            runCatching {
                Toolkit.getDefaultToolkit().removeAWTEventListener(controller)
            }
            controller.dispose()
        }
    }
}

private const val HAND_CURSOR_EVENT_MASK =
    AWTEvent.MOUSE_MOTION_EVENT_MASK or AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_WHEEL_EVENT_MASK

private class HandCursorController(private val window: ComposeWindow) : AWTEventListener {
    private val handCursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    private var overridden: Component? = null
    private var cursorBeforeOverride: Cursor? = null
    private var pending: MouseEvent? = null
    private var invokeLaterScheduled = false
    private var pendingForce = false
    private var hasWheelEvent = false
    private var lastWheelEventNanos = 0L
    private var lastLookupNanos = 0L
    private var lastCheckedSource: Component? = null
    private var lastCheckedPoint: Point? = null
    private var disposed = false
    private var scheduledFireNanos = 0L
    private val deferredUpdateTimer = Timer(WHEEL_IDLE_REFRESH_DELAY_MS) {
        scheduledFireNanos = 0L
        update(force = true)
    }.apply {
        isRepeats = false
    }

    private fun scheduleDeferredUpdate(delayMs: Int, now: Long) {
        val clampedDelayMs = delayMs.coerceAtLeast(1)
        val targetFireNanos = now + clampedDelayMs * 1_000_000L
        if (deferredUpdateTimer.isRunning && targetFireNanos <= scheduledFireNanos) return
        scheduledFireNanos = targetFireNanos
        deferredUpdateTimer.initialDelay = clampedDelayMs
        deferredUpdateTimer.restart()
    }

    override fun eventDispatched(event: AWTEvent) {
        if (disposed) return
        val mouseEvent = event as? MouseEvent ?: return
        val source = mouseEvent.component ?: return
        if (source !== window && !SwingUtilities.isDescendingFrom(source, window)) return

        val now = System.nanoTime()
        if (mouseEvent is MouseWheelEvent) {
            hasWheelEvent = true
            lastWheelEventNanos = now
            pending = mouseEvent
            pendingForce = true
            scheduleDeferredUpdate(WHEEL_IDLE_REFRESH_DELAY_MS, now)
            return
        }

        val isMotion = mouseEvent.id == MouseEvent.MOUSE_MOVED &&
            (mouseEvent.modifiersEx and ANY_BUTTON_DOWN_MASK == 0)
        if (isMotion) {
            if (hasWheelEvent) {
                val wheelElapsed = now - lastWheelEventNanos
                if (wheelElapsed < WHEEL_QUIET_WINDOW_NANOS) {
                    pending = mouseEvent
                    pendingForce = true
                    val remainingMs = ((WHEEL_QUIET_WINDOW_NANOS - wheelElapsed) / 1_000_000L).toInt().coerceAtLeast(1)
                    scheduleDeferredUpdate(remainingMs, now)
                    return
                }
            }
            if (lastLookupNanos != 0L) {
                val elapsed = now - lastLookupNanos
                if (elapsed < MOTION_THROTTLE_NANOS) {
                    pending = mouseEvent
                    val remainingMs = ((MOTION_THROTTLE_NANOS - elapsed) / 1_000_000L).toInt().coerceAtLeast(1)
                    scheduleDeferredUpdate(remainingMs, now)
                    return
                }
            }
        }

        deferredUpdateTimer.stop()
        scheduledFireNanos = 0L
        pending = mouseEvent
        if (!isMotion) pendingForce = true
        if (!invokeLaterScheduled) {
            invokeLaterScheduled = true
            SwingUtilities.invokeLater {
                invokeLaterScheduled = false
                update(force = false)
            }
        }
    }

    private fun update(force: Boolean) {
        val effectiveForce = force || pendingForce
        pendingForce = false
        if (disposed) return
        val event = pending ?: return
        pending = null
        val source = event.component ?: return
        if (event.id == MouseEvent.MOUSE_EXITED || event.modifiersEx and ANY_BUTTON_DOWN_MASK != 0) {
            lastCheckedSource = null
            lastCheckedPoint = null
            release()
            return
        }
        val point = event.point
        if (!effectiveForce && source === lastCheckedSource) {
            val prev = lastCheckedPoint
            if (prev != null &&
                abs(point.x - prev.x) < MIN_MOVE_DELTA_PX &&
                abs(point.y - prev.y) < MIN_MOVE_DELTA_PX
            ) {
                return
            }
        }
        lastLookupNanos = System.nanoTime()
        lastCheckedSource = source
        lastCheckedPoint = Point(point)
        if (isOverClickable(source, event)) apply(source) else release()
    }

    private fun apply(component: Component) {
        if (overridden === component && component.cursor === handCursor) return
        val current = component.cursor
        if (current !== handCursor && current.type != Cursor.DEFAULT_CURSOR) {
            overridden = null
            return
        }
        release()
        cursorBeforeOverride = if (component.isCursorSet) current else null
        overridden = component
        component.cursor = handCursor
    }

    fun dispose() {
        disposed = true
        deferredUpdateTimer.stop()
        scheduledFireNanos = 0L
        invokeLaterScheduled = false
        pendingForce = false
        hasWheelEvent = false
        pending = null
        lastCheckedSource = null
        lastCheckedPoint = null
        release()
    }

    fun release() {
        val component = overridden ?: return
        overridden = null
        if (component.cursor === handCursor) component.cursor = cursorBeforeOverride
        cursorBeforeOverride = null
    }

    @OptIn(ExperimentalComposeUiApi::class, ComposeToolingApi::class)
    private fun isOverClickable(source: Component, event: MouseEvent): Boolean {
        val pointInContent = SwingUtilities.convertPoint(source, event.point, window.contentPane)
        val scale = window.graphicsConfiguration?.defaultTransform?.scaleX?.toFloat() ?: 1f
        val position = Offset(pointInContent.x * scale, pointInContent.y * scale)
        val target = runCatching {
            val owner = window.semanticsOwners.lastOrNull { owner ->
                owner.rootSemanticsNode.boundsInWindow.contains(position)
            } ?: return false
            findClickable(owner.rootSemanticsNode, position)
        }.getOrNull() ?: return false
        val config = target.config
        return !config.contains(SemanticsProperties.Disabled) &&
            !config.contains(SemanticsProperties.EditableText) &&
            !config.contains(SemanticsActions.SetText)
    }

    private fun findClickable(node: SemanticsNode, position: Offset): SemanticsNode? {
        val children = node.children
        for (index in children.indices.reversed()) {
            val child = children[index]
            if (child.boundsInWindow.contains(position)) {
                findClickable(child, position)?.let { return it }
            }
        }
        return node.takeIf { it.config.contains(SemanticsActions.OnClick) }
    }

    private companion object {
        const val ANY_BUTTON_DOWN_MASK =
            MouseEvent.BUTTON1_DOWN_MASK or MouseEvent.BUTTON2_DOWN_MASK or MouseEvent.BUTTON3_DOWN_MASK
        const val WHEEL_IDLE_REFRESH_DELAY_MS = 120
        const val WHEEL_QUIET_WINDOW_NANOS = 120_000_000L
        const val MOTION_THROTTLE_NANOS = 32_000_000L
        const val MIN_MOVE_DELTA_PX = 2
    }
}

private const val AUTOSCROLL_DEAD_ZONE = 15.0
private const val AUTOSCROLL_SPEED_FACTOR = 0.04
private const val AUTOSCROLL_SPEED_EXPONENT = 2.2

private val AutoscrollPanningIcons = intArrayOf(
    Cursor.NW_RESIZE_CURSOR, Cursor.N_RESIZE_CURSOR, Cursor.NE_RESIZE_CURSOR,
    Cursor.W_RESIZE_CURSOR, Cursor.MOVE_CURSOR, Cursor.E_RESIZE_CURSOR,
    Cursor.SW_RESIZE_CURSOR, Cursor.S_RESIZE_CURSOR, Cursor.SE_RESIZE_CURSOR,
).map { PointerIcon(Cursor.getPredefinedCursor(it)) }

private class AutoscrollSession(val component: Component, val origin: Point) {
    var moved = false
    var toggled = false
    var icon by mutableStateOf(AutoscrollPanningIcons[4])
}

internal fun desktopAutoscrollVelocity(distance: Double): Double =
    if (abs(distance) <= AUTOSCROLL_DEAD_ZONE) 0.0
    else distance.sign * AUTOSCROLL_SPEED_FACTOR * abs(distance).pow(AUTOSCROLL_SPEED_EXPONENT)

private val Component.displayScale: Double
    get() = System.getProperty("sun.java2d.uiScale")?.toDoubleOrNull() ?: awtScale

private val Component.awtScale: Double
    get() = graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0

internal fun postPreciseWheel(
    component: Component,
    pointer: Point,
    pixels: Double,
    horizontal: Boolean,
    modifiers: Int,
    postEvent: (MouseWheelEvent) -> Unit = { Toolkit.getDefaultToolkit().systemEventQueue.postEvent(it) },
): Double {
    if (abs(pixels) < 1.0) return pixels
    val extent = ((if (horizontal) component.width else component.height) * component.awtScale).coerceAtLeast(1.0)
    val pixelsPerRotation = if (PlatformPaths.currentOS == PlatformPaths.OS.WINDOWS) extent / 20.0 else sqrt(extent)
    val local = Point(pointer).also { SwingUtilities.convertPointFromScreen(it, component) }
    val shift = if (horizontal) InputEvent.SHIFT_DOWN_MASK else 0
    postEvent(
        MouseWheelEvent(
            component,
            MouseEvent.MOUSE_WHEEL,
            System.currentTimeMillis(),
            (modifiers and InputEvent.SHIFT_DOWN_MASK.inv()) or shift,
            local.x,
            local.y,
            pointer.x,
            pointer.y,
            0,
            false,
            MouseWheelEvent.WHEEL_UNIT_SCROLL,
            1,
            0,
            pixels / pixelsPerRotation,
        ),
    )
    return 0.0
}

/**
 * Provides browser-style middle-click panning (hold-drag or click-toggle radial autoscroll).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MiddleClickAutoscroll(content: @Composable () -> Unit) {
    if ((PlatformPaths.currentOS != PlatformPaths.OS.LINUX && PlatformPaths.currentOS != PlatformPaths.OS.WINDOWS) || GraphicsEnvironment.isHeadless()) {
        content()
        return
    }
    var active by remember { mutableStateOf<AutoscrollSession?>(null) }
    val windowInfo = LocalWindowInfo.current

    Box(
        propagateMinConstraints = true,
        modifier = Modifier
            .fillMaxSize()
            .pointerHoverIcon(active?.icon ?: PointerIcon.Default, overrideDescendants = active != null)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val current = active
                        val isMiddle = event.button == PointerButton.Tertiary
                        val consume = when (event.type) {
                            PointerEventType.Press -> {
                                active = if (current == null && isMiddle) startAutoscrollSession(event) else null
                                current != null || active != null
                            }
                            PointerEventType.Release -> {
                                if (current != null && isMiddle) {
                                    if (current.moved) active = null else current.toggled = true
                                }
                                current != null && isMiddle
                            }
                            else -> false
                        }
                        if (consume) event.changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        content()
    }

    active?.let { scroll ->
        DisposableEffect(scroll) {
            val stopOnKey = KeyEventDispatcher { event ->
                if (event.id == KeyEvent.KEY_PRESSED) active = null
                true
            }
            val focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
            focusManager.addKeyEventDispatcher(stopOnKey)
            onDispose { focusManager.removeKeyEventDispatcher(stopOnKey) }
        }
        LaunchedEffect(scroll) {
            var pendingX = 0.0
            var pendingY = 0.0
            var lastFrame = withFrameNanos { it }
            while (windowInfo.isWindowFocused) {
                val frame = withFrameNanos { it }
                val elapsedSeconds = (frame - lastFrame) / 1e9
                lastFrame = frame
                val pointer = MouseInfo.getPointerInfo()?.location ?: continue
                val component = scroll.component
                val unitsPerAwt = component.awtScale / (component.displayScale * component.displayScale)
                val velocityX = desktopAutoscrollVelocity((pointer.x - scroll.origin.x) * unitsPerAwt)
                val velocityY = desktopAutoscrollVelocity((pointer.y - scroll.origin.y) * unitsPerAwt)
                if (velocityX != 0.0 || velocityY != 0.0) scroll.moved = true
                scroll.icon = AutoscrollPanningIcons[(velocityY.sign.toInt() + 1) * 3 + velocityX.sign.toInt() + 1]
                val buttons = if (scroll.toggled) 0 else InputEvent.BUTTON2_DOWN_MASK
                pendingX += velocityX * component.displayScale * elapsedSeconds
                pendingY += velocityY * component.displayScale * elapsedSeconds
                pendingX = postPreciseWheel(component, pointer, pendingX, horizontal = true, buttons)
                pendingY = postPreciseWheel(component, pointer, pendingY, horizontal = false, buttons)
            }
            active = null
        }
    }
}

private fun startAutoscrollSession(event: PointerEvent): AutoscrollSession? {
    val component = event.awtEventOrNull?.component ?: return null
    val origin = MouseInfo.getPointerInfo()?.location ?: return null
    return AutoscrollSession(component, origin)
}

private const val AWT_WHEEL_LEFT = 4
private const val AWT_WHEEL_RIGHT = 5
private const val AWT_THUMB_BACK = 6
private const val AWT_THUMB_FORWARD = 7
private const val COMPOSE_BACK_BUTTON = 4
private const val COMPOSE_FORWARD_BUTTON = 5
private const val HORIZONTAL_WHEEL_SCROLL_AMOUNT = 3

private fun maskForButtonSafe(button: Int): Int =
    runCatching { InputEvent.getMaskForButton(button) }.getOrDefault(0)

private val AWT_THUMB_BACK_MASK by lazy { maskForButtonSafe(AWT_THUMB_BACK) }
private val AWT_THUMB_FORWARD_MASK by lazy { maskForButtonSafe(AWT_THUMB_FORWARD) }
private val COMPOSE_BACK_MASK by lazy { maskForButtonSafe(COMPOSE_BACK_BUTTON) }
private val COMPOSE_FORWARD_MASK by lazy { maskForButtonSafe(COMPOSE_FORWARD_BUTTON) }
private val LINUX_THUMB_BUTTON_MASK by lazy { AWT_THUMB_BACK_MASK or AWT_THUMB_FORWARD_MASK }

@Volatile
private var extendedMouseButtonsInstalled = false
private object ExtendedMouseButtonsLock

/**
 * Remaps X11/AWT horizontal wheel buttons (4/5 -> shifted wheel) and thumb Back/Forward buttons
 * (6/7 -> 4/5) once the window peer exists so Linux mouse navigation aligns with Compose Desktop.
 */
fun installLinuxExtendedMouseButtons() {
    if (PlatformPaths.currentOS != PlatformPaths.OS.LINUX || GraphicsEnvironment.isHeadless()) return
    synchronized(ExtendedMouseButtonsLock) {
        if (extendedMouseButtonsInstalled) return
        extendedMouseButtonsInstalled = true
    }
    runCatching {
        Toolkit.getDefaultToolkit().systemEventQueue.push(LinuxExtendedMouseButtonQueue())
    }
}

internal class LinuxThumbButtonState {
    var backHeld: Boolean = false
    var forwardHeld: Boolean = false

    fun reset() {
        backHeld = false
        forwardHeld = false
    }
}

private fun remapThumbModifiers(
    modifiersEx: Int,
    backDown: Boolean,
    forwardDown: Boolean,
): Int {
    var mapped = modifiersEx and LINUX_THUMB_BUTTON_MASK.inv() and (COMPOSE_BACK_MASK or COMPOSE_FORWARD_MASK).inv()
    if (backDown && COMPOSE_BACK_MASK != 0) mapped = mapped or COMPOSE_BACK_MASK
    if (forwardDown && COMPOSE_FORWARD_MASK != 0) mapped = mapped or COMPOSE_FORWARD_MASK
    return mapped
}

private fun buildRemappedMouseEvent(
    component: Component,
    source: MouseEvent,
    modifiersEx: Int,
    targetButton: Int,
): MouseEvent = runCatching {
    MouseEvent(
        component,
        source.id,
        source.`when`,
        modifiersEx,
        source.x,
        source.y,
        source.xOnScreen,
        source.yOnScreen,
        source.clickCount,
        source.isPopupTrigger,
        targetButton,
    )
}.getOrElse {
    object : MouseEvent(
        component,
        source.id,
        source.`when`,
        modifiersEx,
        source.x,
        source.y,
        source.xOnScreen,
        source.yOnScreen,
        source.clickCount,
        source.isPopupTrigger,
        MouseEvent.NOBUTTON,
    ) {
        override fun getButton(): Int = targetButton
    }
}

internal fun translateLinuxExtendedMouseEvent(
    event: AWTEvent,
    state: LinuxThumbButtonState = LinuxThumbButtonState(),
): AWTEvent? {
    if (event !is MouseEvent || event is MouseWheelEvent) return event
    val btn = event.button
    val hasThumbMask = (event.modifiersEx and LINUX_THUMB_BUTTON_MASK) != 0
    val hasHeldThumb = state.backHeld || state.forwardHeld
    if (btn in 0..3 && !hasThumbMask && !hasHeldThumb) return event

    val component = event.component ?: return event
    val hasBackMask = (event.modifiersEx and AWT_THUMB_BACK_MASK) != 0
    val hasForwardMask = (event.modifiersEx and AWT_THUMB_FORWARD_MASK) != 0
    if (event.id != MouseEvent.MOUSE_PRESSED &&
        event.id != MouseEvent.MOUSE_RELEASED &&
        event.id != MouseEvent.MOUSE_CLICKED
    ) {
        val mappedMods = remapThumbModifiers(
            modifiersEx = event.modifiersEx,
            backDown = state.backHeld || hasBackMask,
            forwardDown = state.forwardHeld || hasForwardMask,
        )
        return buildRemappedMouseEvent(component, event, mappedMods, btn)
    }

    val isPress = event.id == MouseEvent.MOUSE_PRESSED
    val isRelease = event.id == MouseEvent.MOUSE_RELEASED
    return when (btn) {
        AWT_THUMB_BACK -> {
            if (isPress) state.backHeld = true else if (isRelease) state.backHeld = false
            val backDown = if (isRelease) false else (state.backHeld || hasBackMask)
            val forwardDown = state.forwardHeld || hasForwardMask
            val mappedMods = remapThumbModifiers(event.modifiersEx, backDown, forwardDown)
            buildRemappedMouseEvent(component, event, mappedMods, COMPOSE_BACK_BUTTON)
        }
        AWT_THUMB_FORWARD -> {
            if (isPress) state.forwardHeld = true else if (isRelease) state.forwardHeld = false
            val backDown = state.backHeld || hasBackMask
            val forwardDown = if (isRelease) false else (state.forwardHeld || hasForwardMask)
            val mappedMods = remapThumbModifiers(event.modifiersEx, backDown, forwardDown)
            buildRemappedMouseEvent(component, event, mappedMods, COMPOSE_FORWARD_BUTTON)
        }
        AWT_WHEEL_LEFT -> linuxHorizontalScrollEvent(event, component, rotation = -1)
        AWT_WHEEL_RIGHT -> linuxHorizontalScrollEvent(event, component, rotation = 1)
        else -> {
            val mappedMods = remapThumbModifiers(
                modifiersEx = event.modifiersEx,
                backDown = state.backHeld || hasBackMask,
                forwardDown = state.forwardHeld || hasForwardMask,
            )
            buildRemappedMouseEvent(component, event, mappedMods, btn)
        }
    }
}

private fun linuxHorizontalScrollEvent(source: MouseEvent, component: Component, rotation: Int): AWTEvent? {
    if (source.id != MouseEvent.MOUSE_PRESSED) return null
    return MouseWheelEvent(
        component,
        MouseEvent.MOUSE_WHEEL,
        source.`when`,
        source.modifiersEx or InputEvent.SHIFT_DOWN_MASK,
        source.x,
        source.y,
        source.xOnScreen,
        source.yOnScreen,
        0,
        false,
        MouseWheelEvent.WHEEL_UNIT_SCROLL,
        HORIZONTAL_WHEEL_SCROLL_AMOUNT,
        rotation,
        rotation.toDouble(),
    )
}

private class LinuxExtendedMouseButtonQueue : EventQueue() {
    private val thumbButtonState = LinuxThumbButtonState()

    override fun dispatchEvent(event: AWTEvent) {
        if (event is WindowEvent &&
            (event.id == WindowEvent.WINDOW_DEACTIVATED || event.id == WindowEvent.WINDOW_LOST_FOCUS)
        ) {
            thumbButtonState.reset()
        }
        val translated = runCatching { translateLinuxExtendedMouseEvent(event, thumbButtonState) }.getOrDefault(event)
        if (translated != null) {
            super.dispatchEvent(translated)
        }
    }
}
