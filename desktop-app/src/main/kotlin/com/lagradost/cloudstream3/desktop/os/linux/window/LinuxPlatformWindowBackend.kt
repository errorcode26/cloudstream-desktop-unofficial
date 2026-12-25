package com.lagradost.cloudstream3.desktop.os.linux.window

import com.lagradost.cloudstream3.desktop.os.linux.player.LinuxPlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.PlatformWindowBackend
import com.lagradost.cloudstream3.desktop.player.webview.NativePlayerBridge
import com.lagradost.common.logging.AppLogger
import com.sun.jna.Native
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Frame
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.ContainerAdapter
import java.awt.event.ContainerEvent
import java.awt.image.BufferedImage
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JFrame
import javax.swing.RootPaneContainer
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

internal class LinuxPlatformWindowBackend : PlatformWindowBackend {
    override val supportsOverlayShield: Boolean = true

    private data class PipWindowState(
        val window: Window,
        var bounds: Rectangle,
        val extendedState: Int,
        val alwaysOnTop: Boolean,
        val fullscreenDevice: GraphicsDevice?,
    )

    private data class FullscreenWindowState(
        val window: JFrame,
        val device: GraphicsDevice?,
        val previousExtendedState: Int,
    )

    private var fullscreenState: FullscreenWindowState? = null
    private var prePipState: PipWindowState? = null
    private var pipTransition = 0L

    override fun initEnvironment() {
        System.setProperty("sun.awt.noerasebackground", "true")
        // Avoid Java2D XRender Picture errors (RenderBadPicture) on 16-bit Xvnc/mixed-depth Canvas hosts.
        System.setProperty("sun.java2d.xrender", "false")
    }

    override fun enterFullscreen(frame: JFrame) {
        try {
            if (fullscreenState?.window === frame) return
            val device = frame.graphicsConfiguration?.device
                ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
            val previousExtendedState = frame.extendedState
            if (device.isFullScreenSupported) {
                device.fullScreenWindow = frame
                fullscreenState = FullscreenWindowState(frame, device, previousExtendedState)
            } else {
                frame.extendedState = frame.extendedState or JFrame.MAXIMIZED_BOTH
                fullscreenState = FullscreenWindowState(frame, null, previousExtendedState)
            }
            applyX11DarkBackground(frame)
            SwingUtilities.invokeLater { applyX11DarkBackground(frame) }
        } catch (e: Throwable) {
            AppLogger.w("LinuxWindowBackend", "Fullscreen enter fallback failed: ${e.message}")
        }
    }

    override fun exitFullscreen(frame: JFrame) {
        try {
            val saved = fullscreenState?.takeIf { it.window === frame }
            val device = findFullscreenDevice(frame)
            if (device != null) {
                device.fullScreenWindow = null
            } else if (saved != null && saved.device == null) {
                frame.extendedState = saved.previousExtendedState
            }
            if (saved != null) fullscreenState = null
            applyX11DarkBackground(frame)
            SwingUtilities.invokeLater { applyX11DarkBackground(frame) }
        } catch (e: Throwable) {
            AppLogger.w("LinuxWindowBackend", "Fullscreen exit fallback failed: ${e.message}")
        }
    }

    private fun findFullscreenDevice(window: Window): GraphicsDevice? {
        // A window can acquire a different graphics configuration while the
        // original device still owns the AWT fullscreen session.
        val savedDevice = fullscreenState?.takeIf { it.window === window }?.device
        return savedDevice?.takeIf { it.fullScreenWindow === window }
            ?: GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
                .firstOrNull { it.fullScreenWindow === window }
    }

    private val hookedContainers: MutableSet<Container> =
        Collections.newSetFromMap(WeakHashMap())

    private fun applyX11DarkBackground(window: Window) {
        if (!window.isDisplayable) return
        val xid = runCatching { Native.getComponentID(window) }.getOrDefault(0L)
        if (xid != 0L) {
            LinuxPlayerNativeHost.applyDarkWindowBackground(xid)
        }
    }

    private fun paintComponentTreeBlack(rootWindow: Window, comp: Component) {
        // Leave heavyweight java.awt.Canvas (Skiko HardwareLayer) untouched so its GL surface pixmap stays intact.
        if (comp !is java.awt.Canvas) {
            comp.background = Color.BLACK
        }
        if (comp is Container) {
            if (hookedContainers.add(comp)) {
                comp.addContainerListener(
                    object : ContainerAdapter() {
                        override fun componentAdded(e: ContainerEvent) {
                            paintComponentTreeBlack(rootWindow, e.child)
                            SwingUtilities.invokeLater { applyX11DarkBackground(rootWindow) }
                        }
                    },
                )
            }
            comp.components.forEach { child -> paintComponentTreeBlack(rootWindow, child) }
        }
    }

    override fun applyDarkWindowChrome(window: Window) {
        runCatching {
            window.background = Color.BLACK
            if (window is RootPaneContainer) {
                window.rootPane?.let { paintComponentTreeBlack(window, it) }
            }
            paintComponentTreeBlack(window, window)
            applyX11DarkBackground(window)
            SwingUtilities.invokeLater { applyX11DarkBackground(window) }
        }
    }

    override fun setNativePipMode(window: Window, enabled: Boolean) {
        if (!window.isDisplayable) return
        try {
            val xid = Native.getComponentID(window)
            val frame = window as? Frame
            if (enabled) {
                if (prePipState?.window === window) return
                val config = window.graphicsConfiguration
                val fullscreenDevice = findFullscreenDevice(window)
                fullscreenDevice?.fullScreenWindow = null
                val saved = PipWindowState(
                    window, window.bounds, frame?.extendedState ?: Frame.NORMAL,
                    window.isAlwaysOnTop, fullscreenDevice,
                )
                prePipState = saved
                pipTransition++

                val workArea = Rectangle(config.bounds)
                val insets = Toolkit.getDefaultToolkit().getScreenInsets(config)
                workArea.x += insets.left
                workArea.y += insets.top
                workArea.width -= insets.left + insets.right
                workArea.height -= insets.top + insets.bottom
                val pipWidth = 400
                val pipHeight = 225
                val margin = 20
                val target = Rectangle(
                    workArea.x + workArea.width - pipWidth - margin,
                    workArea.y + workArea.height - pipHeight - margin,
                    pipWidth, pipHeight,
                )

                val enterFloatingWindow = {
                    // Change the existing X11 peer in place so the embedded mpv
                    // and WebKit windows survive the transition.
                    saved.bounds = window.bounds
                    NativePlayerBridge.setPipSubclass(xid, true)
                    window.isAlwaysOnTop = true
                    // AWT keeps its original decoration insets because we did
                    // not recreate the peer. Size the client area explicitly.
                    val placePipWindow = {
                        val awtInsets = window.insets
                        window.setBounds(
                            target.x, target.y,
                            target.width + awtInsets.left + awtInsets.right,
                            target.height + awtInsets.top + awtInsets.bottom,
                        )
                    }
                    placePipWindow()
                    SwingUtilities.invokeLater {
                        if (prePipState === saved && window.isDisplayable) placePipWindow()
                    }
                }
                if (frame != null && (saved.extendedState and Frame.MAXIMIZED_BOTH) != 0) {
                    // Wait for the window manager's unmaximize geometry before
                    // storing the normal bounds or applying the floating size.
                    val maximizedBounds = Rectangle(window.bounds)
                    frame.extendedState = Frame.NORMAL
                    val deadline = System.nanoTime() + 500_000_000L
                    javax.swing.Timer(20, null).apply {
                        addActionListener {
                            if (prePipState !== saved || !window.isDisplayable) {
                                stop()
                            } else if (((frame.extendedState and Frame.MAXIMIZED_BOTH) == 0 && window.bounds != maximizedBounds) ||
                                System.nanoTime() >= deadline) {
                                stop()
                                enterFloatingWindow()
                            }
                        }
                        start()
                    }
                } else {
                    enterFloatingWindow()
                }
            } else {
                val saved = prePipState?.takeIf { it.window === window } ?: return
                prePipState = null
                val transition = ++pipTransition
                NativePlayerBridge.setPipSubclass(xid, false)
                window.isAlwaysOnTop = saved.alwaysOnTop
                window.bounds = saved.bounds
                // AWT's resize request can clear a simultaneous maximize request.
                // Restore the original placement after applying the normal bounds.
                SwingUtilities.invokeLater {
                    if (pipTransition == transition && window.isDisplayable) {
                        frame?.extendedState = saved.extendedState
                        saved.fullscreenDevice?.fullScreenWindow = window
                    }
                }
            }
        } catch (e: Throwable) {
            AppLogger.w("LinuxWindowBackend", "Picture-in-Picture transition failed: ${e.message}")
        }
    }

    override fun beginWindowDrag(window: Window) {
        if (window.isDisplayable) LinuxPlayerNativeHost.beginWindowMoveResize(Native.getComponentID(window), 8)
    }

    override fun beginWindowResize(window: Window, direction: String) {
        if (!window.isDisplayable) return
        val edge = when (direction) {
            "top-left" -> 0
            "top" -> 1
            "top-right" -> 2
            "right" -> 3
            "bottom-right" -> 4
            "bottom" -> 5
            "bottom-left" -> 6
            "left" -> 7
            else -> return
        }
        LinuxPlayerNativeHost.beginWindowMoveResize(Native.getComponentID(window), edge)
    }

    override fun showOverlayShield(owner: Window, artwork: BufferedImage): Window? {
        if (GraphicsEnvironment.isHeadless() || !owner.isShowing) return null
        val content = (owner as? RootPaneContainer)?.contentPane ?: owner
        if (!content.isShowing || content.width <= 0 || content.height <= 0) return null
        val w = artwork.width
        val h = artwork.height
        if (w <= 0 || h <= 0) return null

        val ownerXid = runCatching { Native.getComponentID(owner) }.getOrDefault(0L)
        if (ownerXid == 0L) return null

        val pt = SwingUtilities.convertPoint(content, 0, 0, owner)
        val insets = owner.insets
        val transform = content.graphicsConfiguration?.defaultTransform
            ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice?.defaultConfiguration?.defaultTransform
        val scaleX = transform?.scaleX?.takeIf { it > 0.0 } ?: 1.0
        val scaleY = transform?.scaleY?.takeIf { it > 0.0 } ?: 1.0
        val relX = ((pt.x - (insets?.left ?: 0)) * scaleX).roundToInt()
        val relY = ((pt.y - (insets?.top ?: 0)) * scaleY).roundToInt()
        val argb = artwork.getRGB(0, 0, w, h, null, 0, w)

        val shieldHandle = LinuxPlayerNativeHost.createOverlayShield(ownerXid, relX, relY, w, h, argb)
        if (shieldHandle == 0L) return null

        // Return an unshown lightweight Window handle so AWT never maps a blank peer while dispose() frees the X11 shield.
        return object : Window(owner) {
            private val disposed = AtomicBoolean(false)

            init {
                name = "Player return artwork"
                focusableWindowState = false
                setAutoRequestFocus(false)
            }

            override fun dispose() {
                if (disposed.compareAndSet(false, true)) {
                    LinuxPlayerNativeHost.destroyOverlayShield(shieldHandle)
                }
                super.dispose()
            }
        }
    }
}
