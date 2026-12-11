package com.lagradost.cloudstream3.desktop.os.windows.window

import com.lagradost.cloudstream3.desktop.platform.DefaultAwtWindowBackend
import com.lagradost.cloudstream3.desktop.platform.PlatformWindowBackend
import com.lagradost.cloudstream3.desktop.player.webview.NativePlayerBridge
import com.lagradost.common.logging.AppLogger
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.GDI32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinGDI
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.PointerByReference
import java.awt.Rectangle
import java.awt.Window
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import javax.swing.JFrame
import javax.swing.JWindow
import javax.swing.RootPaneContainer

private interface Win32KernelEnv : Library {
    fun SetEnvironmentVariableW(name: WString, value: WString): Boolean

    companion object {
        val INSTANCE: Win32KernelEnv by lazy {
            Native.load("kernel32", Win32KernelEnv::class.java)
        }
    }
}

private interface Win32UserCapture : Library {
    fun ReleaseCapture(): Boolean

    companion object {
        val INSTANCE: Win32UserCapture by lazy {
            Native.load("user32", Win32UserCapture::class.java)
        }
    }
}

internal class WindowsPlatformWindowBackend : PlatformWindowBackend {
    companion object {
        private const val TAG = "WindowsWindowBackend"
        private const val WINDOW_BACKGROUND_RGB = 0x0D0D0D
        private const val WINDOW_TEXT_RGB = 0xF5F7F8
        private const val WM_SYSCOMMAND = 0x0112
        private const val SC_MOVE_DRAG = 0xF012
        private const val WS_EX_NOACTIVATE = 0x08000000
    }

    override val supportsOverlayShield: Boolean = true
    private var prePipBounds: Rectangle? = null

    override fun initEnvironment() {
        System.setProperty("sun.awt.noerasebackground", "true")
        try {
            // WebView2 can paint its default white before the controller callback runs.
            if (!Win32KernelEnv.INSTANCE.SetEnvironmentVariableW(
                    WString("WEBVIEW2_DEFAULT_BACKGROUND_COLOR"),
                    WString("00000000"),
                )
            ) {
                AppLogger.w(TAG, "Could not set initial WebView2 background")
            }
            Win32KernelEnv.INSTANCE.SetEnvironmentVariableW(
                WString("WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS"),
                WString("--allow-file-access-from-files --disable-web-security --allow-running-insecure-content --default-background-color=00000000 --disk-cache-size=1 --disable-application-cache --aggressive-cache-discard"),
            )
        } catch (e: Exception) {
            AppLogger.e(TAG, "initEnvironment failed", e)
        }
    }

    override fun enterFullscreen(frame: JFrame) {
        try {
            val hwnd = Native.getComponentID(frame)
            NativePlayerBridge.setFullscreen(
                hwnd = hwnd,
                fullscreen = true,
                x = 0,
                y = 0,
                width = 0,
                height = 0,
            )
            AppLogger.i("Entered borderless fullscreen via native bridge (hwnd=0x${hwnd.toString(16)})")
        } catch (e: Exception) {
            AppLogger.e(TAG, "enterFullscreen failed", e)
            runCatching { DefaultAwtWindowBackend.enterFullscreen(frame) }
        }
    }

    override fun exitFullscreen(frame: JFrame) {
        try {
            val hwnd = Native.getComponentID(frame)
            NativePlayerBridge.setFullscreen(
                hwnd = hwnd,
                fullscreen = false,
                x = 0,
                y = 0,
                width = 0,
                height = 0,
            )
            AppLogger.i("Exited borderless fullscreen via native bridge (hwnd=0x${hwnd.toString(16)})")
        } catch (e: Exception) {
            AppLogger.e(TAG, "exitFullscreen failed", e)
            runCatching { DefaultAwtWindowBackend.exitFullscreen(frame) }
        }
    }

    override fun applyDarkWindowChrome(window: Window) {
        if (!window.isDisplayable) return
        try {
            val hwnd = Native.getComponentID(window)
            NativePlayerBridge.applyWindowChrome(
                hwnd = hwnd,
                darkMode = true,
                captionColorRgb = WINDOW_BACKGROUND_RGB,
                borderColorRgb = WINDOW_BACKGROUND_RGB,
                textColorRgb = WINDOW_TEXT_RGB,
            )
        } catch (e: Throwable) {
            AppLogger.e(TAG, "applyDarkWindowChrome failed", e)
        }
    }

    override fun setNativePipMode(window: Window, enabled: Boolean) {
        if (!window.isDisplayable) return
        try {
            val hwnd = Native.getComponentID(window)
            if (enabled) {
                prePipBounds = window.bounds
                val bounds = window.graphicsConfiguration.bounds
                val scaleX = window.graphicsConfiguration.defaultTransform.scaleX
                val scaleY = window.graphicsConfiguration.defaultTransform.scaleY
                val width = (400 * scaleX).toInt()
                val height = (225 * scaleY).toInt()
                val x = bounds.x + bounds.width - width - (20 * scaleX).toInt()
                val y = bounds.y + bounds.height - height - (40 * scaleY).toInt()

                NativePlayerBridge.setFullscreen(hwnd = hwnd, fullscreen = true, x = 0, y = 0, width = 0, height = 0)
                // Suppress WM_DPICHANGED while dragging the borderless PiP window across monitors.
                NativePlayerBridge.setPipSubclass(hwnd, true)

                val hWin = WinDef.HWND(Pointer(hwnd))
                val hwndTopMost = WinDef.HWND(Pointer(-1L))
                User32.INSTANCE.SetWindowPos(hWin, hwndTopMost, x, y, width, height, 0x0040)
            } else {
                NativePlayerBridge.setPipSubclass(hwnd, false)
                NativePlayerBridge.setFullscreen(hwnd = hwnd, fullscreen = false, x = 0, y = 0, width = 0, height = 0)
                val hWin = WinDef.HWND(Pointer(hwnd))
                val hwndNoTopMost = WinDef.HWND(Pointer(-2L))
                val prev = prePipBounds
                if (prev != null) {
                    User32.INSTANCE.SetWindowPos(hWin, hwndNoTopMost, prev.x, prev.y, prev.width, prev.height, 0x0040)
                    prePipBounds = null
                } else {
                    User32.INSTANCE.SetWindowPos(hWin, hwndNoTopMost, 0, 0, 0, 0, 0x0003)
                }
            }
        } catch (e: Throwable) {
            AppLogger.e(TAG, "setNativePipMode failed", e)
        }
    }

    override fun beginWindowDrag(window: Window) {
        val hwnd = Native.getComponentID(window)
        val hWin = WinDef.HWND(Pointer(hwnd))
        Win32UserCapture.INSTANCE.ReleaseCapture()
        User32.INSTANCE.PostMessage(hWin, WM_SYSCOMMAND, WinDef.WPARAM(SC_MOVE_DRAG.toLong()), WinDef.LPARAM(0))
    }

    override fun beginWindowResize(window: Window, direction: String) {
        val hwnd = Native.getComponentID(window)
        val hWin = WinDef.HWND(Pointer(hwnd))
        Win32UserCapture.INSTANCE.ReleaseCapture()
        val hitTest = when (direction) {
            "left" -> 1
            "right" -> 2
            "top" -> 3
            "top-left" -> 4
            "top-right" -> 5
            "bottom" -> 6
            "bottom-left" -> 7
            "bottom-right" -> 8
            else -> 8
        }
        User32.INSTANCE.PostMessage(
            hWin,
            WM_SYSCOMMAND,
            WinDef.WPARAM((0xF000 + hitTest).toLong()),
            WinDef.LPARAM(0),
        )
    }

    override fun showOverlayShield(owner: Window, artwork: BufferedImage): Window? {
        if (!owner.isShowing) return null
        val content = (owner as? RootPaneContainer)?.contentPane ?: owner
        if (!content.isShowing || content.width <= 0 || content.height <= 0) return null
        val location = content.locationOnScreen
        val window = JWindow(owner).apply {
            name = "Player return artwork"
            type = Window.Type.POPUP
            focusableWindowState = false
            setAutoRequestFocus(false)
            bounds = Rectangle(location.x, location.y, content.width, content.height)
            addNotify()
        }
        val handle = WinDef.HWND(Native.getWindowPointer(window))
        val user = User32.INSTANCE
        val style = user.GetWindowLong(handle, WinUser.GWL_EXSTYLE)
        user.SetWindowLong(handle, WinUser.GWL_EXSTYLE, style or WinUser.WS_EX_LAYERED or WS_EX_NOACTIVATE)
        if (!uploadArtwork(handle, artwork)) {
            window.dispose()
            return null
        }
        // Reveal only after the layered buffer holds the rendered frame so Swing paint never flashes blank.
        user.ShowWindow(handle, WinUser.SW_SHOWNOACTIVATE)
        return window
    }

    private fun uploadArtwork(handle: WinDef.HWND, artwork: BufferedImage): Boolean {
        val gdi = GDI32.INSTANCE
        val dc = gdi.CreateCompatibleDC(null) ?: return false
        try {
            val info = WinGDI.BITMAPINFO().apply {
                bmiHeader.biWidth = artwork.width
                bmiHeader.biHeight = -artwork.height
                bmiHeader.biPlanes = 1
                bmiHeader.biBitCount = 32
            }
            val bits = PointerByReference()
            val dib = gdi.CreateDIBSection(dc, info, WinGDI.DIB_RGB_COLORS, bits, null, 0) ?: return false
            val previous = gdi.SelectObject(dc, dib)
            try {
                val pixels = (artwork.raster.dataBuffer as DataBufferInt).data
                bits.value.write(0, pixels, 0, pixels.size)
                return User32.INSTANCE.UpdateLayeredWindow(
                    handle,
                    null,
                    null,
                    WinUser.SIZE(artwork.width, artwork.height),
                    dc,
                    WinDef.POINT(0, 0),
                    0,
                    null,
                    WinUser.ULW_OPAQUE,
                )
            } finally {
                gdi.SelectObject(dc, previous)
                gdi.DeleteObject(dib)
            }
        } finally {
            gdi.DeleteDC(dc)
        }
    }
}
