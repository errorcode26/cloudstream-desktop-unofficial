package com.lagradost.cloudstream3.desktop.player

import com.sun.jna.Native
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
import javax.swing.JWindow
import javax.swing.RootPaneContainer

internal object DesktopPlayerShield {
    private const val WS_EX_NOACTIVATE = 0x08000000

    fun show(owner: Window, artwork: BufferedImage): JWindow? {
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
        // Show the already populated surface. A Swing paint triggered by showing the window
        // would leave the new HWND visible before its first artwork frame.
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
                    handle, null, null, WinUser.SIZE(artwork.width, artwork.height),
                    dc, WinDef.POINT(0, 0), 0, null, WinUser.ULW_OPAQUE,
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
