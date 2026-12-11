package com.lagradost.cloudstream3.desktop.platform

import java.awt.GraphicsEnvironment
import java.awt.Window
import java.awt.image.BufferedImage
import javax.swing.JFrame

interface PlatformWindowBackend {
    val supportsOverlayShield: Boolean

    fun initEnvironment()
    fun enterFullscreen(frame: JFrame)
    fun exitFullscreen(frame: JFrame)
    fun applyDarkWindowChrome(window: Window)
    fun setNativePipMode(window: Window, enabled: Boolean)
    fun beginWindowDrag(window: Window)
    fun beginWindowResize(window: Window, direction: String)
    fun showOverlayShield(owner: Window, artwork: BufferedImage): Window?
}

internal object DefaultAwtWindowBackend : PlatformWindowBackend {
    override val supportsOverlayShield: Boolean = false

    override fun initEnvironment() {
        System.setProperty("sun.awt.noerasebackground", "true")
    }

    override fun enterFullscreen(frame: JFrame) {
        GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.fullScreenWindow = frame
    }

    override fun exitFullscreen(frame: JFrame) {
        GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.fullScreenWindow = null
    }

    override fun applyDarkWindowChrome(window: Window) = Unit

    override fun setNativePipMode(window: Window, enabled: Boolean) = Unit

    override fun beginWindowDrag(window: Window) = Unit

    override fun beginWindowResize(window: Window, direction: String) = Unit

    override fun showOverlayShield(owner: Window, artwork: BufferedImage): Window? = null
}

object DesktopPlatformWindow {
    @Volatile
    var backend: PlatformWindowBackend =
        PlatformBackendRegistry.activeProvider?.createWindowBackend() ?: DefaultAwtWindowBackend
}
