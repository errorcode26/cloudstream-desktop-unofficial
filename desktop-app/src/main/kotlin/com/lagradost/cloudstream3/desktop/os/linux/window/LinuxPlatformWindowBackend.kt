package com.lagradost.cloudstream3.desktop.os.linux.window

import com.lagradost.cloudstream3.desktop.platform.PlatformWindowBackend
import com.lagradost.common.logging.AppLogger
import java.awt.GraphicsEnvironment
import java.awt.Window
import java.awt.image.BufferedImage
import javax.swing.JFrame

internal class LinuxPlatformWindowBackend : PlatformWindowBackend {
    override val supportsOverlayShield: Boolean = false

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

    override fun showOverlayShield(owner: Window, artwork: BufferedImage): Window? = null
}
