package com.lagradost.cloudstream3.desktop.os.windows.player

import com.lagradost.cloudstream3.desktop.platform.player.PlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.player.TrickplayRenderSurface
import com.lagradost.common.logging.AppLogger
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import java.io.File

internal object WindowsPlayerNativeHost : PlayerNativeHost {
    override fun loadNativeLibraries() {
        try {
            val resourcesDir = System.getProperty("compose.application.resources.dir")
            val webviewDll = resourcesDir?.let { File(it, "jni/WebView2Loader.dll") }
            val playerDll = resourcesDir?.let { File(it, "jni/player_bridge.dll") }

            if (webviewDll?.exists() == true && playerDll?.exists() == true) {
                System.load(webviewDll.absolutePath)
                System.load(playerDll.absolutePath)
            } else {
                System.loadLibrary("WebView2Loader")
                System.loadLibrary("player_bridge")
            }
            AppLogger.i("Successfully loaded player_bridge native library")
        } catch (e: Throwable) {
            AppLogger.e("Failed to load player_bridge native library: ${e.message}")
        }
    }

    override fun hidePlaybackWindow(windowHandle: Long) {
        if (windowHandle == 0L) return
        // The native container can be detached from the AWT canvas in fullscreen.
        val flags = WinUser.SWP_HIDEWINDOW or WinUser.SWP_ASYNCWINDOWPOS or WinUser.SWP_NOACTIVATE or
            WinUser.SWP_NOMOVE or WinUser.SWP_NOSIZE or WinUser.SWP_NOZORDER
        User32.INSTANCE.SetWindowPos(HWND(Pointer(windowHandle)), null, 0, 0, 0, 0, flags)
    }

    override fun createTrickplaySurface(): TrickplayRenderSurface {
        val hwnd = try {
            User32.INSTANCE.CreateWindowEx(
                0,
                "STATIC",
                "cs3_trickplay_headless",
                WinUser.WS_POPUP,
                -32000,
                -32000,
                160,
                90,
                null,
                null,
                null,
                null,
            )
        } catch (e: Throwable) {
            AppLogger.w("WindowsPlayerNativeHost", "Headless HWND creation fallback: ${e.message}")
            null
        }
        return WindowsTrickplaySurface(hwnd)
    }

    private class WindowsTrickplaySurface(
        private var hwnd: HWND?,
    ) : TrickplayRenderSurface {
        override fun configureMpv(setOption: (key: String, value: String) -> Unit) {
            val handle = hwnd
            if (handle != null) {
                val widVal = Pointer.nativeValue(handle.pointer)
                setOption("wid", widVal.toString())
                setOption("vo", "gpu")
                setOption("gpu-api", "d3d11")
            } else {
                setOption("vo", "gpu")
                setOption("force-window", "no")
            }
        }

        override fun close() {
            val handle = hwnd ?: return
            hwnd = null
            runCatching { User32.INSTANCE.DestroyWindow(handle) }
        }
    }
}
