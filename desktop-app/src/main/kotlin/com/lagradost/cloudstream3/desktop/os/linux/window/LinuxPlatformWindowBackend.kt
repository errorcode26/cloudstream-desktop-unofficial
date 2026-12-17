package com.lagradost.cloudstream3.desktop.os.linux.window

import com.lagradost.cloudstream3.desktop.os.linux.player.LinuxPlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.PlatformWindowBackend
import com.lagradost.common.logging.AppLogger
import com.sun.jna.Native
import java.awt.GraphicsEnvironment
import java.awt.Window
import java.awt.image.BufferedImage
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JFrame
import javax.swing.RootPaneContainer
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

internal class LinuxPlatformWindowBackend : PlatformWindowBackend {
    override val supportsOverlayShield: Boolean = true

    override fun initEnvironment() {
        System.setProperty("sun.awt.noerasebackground", "true")
        // Avoid Java2D XRender Picture errors (RenderBadPicture) on 16-bit Xvnc/mixed-depth Canvas hosts.
        System.setProperty("sun.java2d.xrender", "false")
    }

    override fun enterFullscreen(frame: JFrame) {
        try {
            val device = frame.graphicsConfiguration?.device
                ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
            if (device.isFullScreenSupported) {
                device.fullScreenWindow = frame
            } else {
                frame.extendedState = frame.extendedState or JFrame.MAXIMIZED_BOTH
            }
        } catch (e: Throwable) {
            AppLogger.w("LinuxWindowBackend", "Fullscreen enter fallback failed: ${e.message}")
        }
    }

    override fun exitFullscreen(frame: JFrame) {
        try {
            val device = frame.graphicsConfiguration?.device
                ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
            if (device.fullScreenWindow === frame) {
                device.fullScreenWindow = null
            }
        } catch (e: Throwable) {
            AppLogger.w("LinuxWindowBackend", "Fullscreen exit fallback failed: ${e.message}")
        }
    }

    override fun applyDarkWindowChrome(window: Window) = Unit

    override fun setNativePipMode(window: Window, enabled: Boolean) = Unit

    override fun beginWindowDrag(window: Window) = Unit

    override fun beginWindowResize(window: Window, direction: String) = Unit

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
