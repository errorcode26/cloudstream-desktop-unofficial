package com.lagradost.cloudstream3.desktop.os.linux.player

import com.lagradost.cloudstream3.desktop.platform.player.PlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.player.TrickplayRenderSurface
import com.lagradost.common.logging.AppLogger
import java.io.File

internal object LinuxPlayerNativeHost : PlayerNativeHost {
    private class LinuxX11TrickplaySurface : TrickplayRenderSurface {
        @Volatile
        private var trickplayWindowId: Long = 0L

        override fun configureMpv(setOption: (key: String, value: String) -> Unit) {
            if (!nativeBridgeLoaded) {
                loadNativeLibraries()
            }
            val xid = if (nativeBridgeLoaded) {
                runCatching { nativeCreateTrickplayWindow() }.getOrDefault(0L)
            } else {
                0L
            }
            trickplayWindowId = xid
            if (xid != 0L) {
                setOption("wid", xid.toString())
                setOption("vo", "x11")
            } else {
                // Headless/no-X11 fallback: never use vo=gpu/gpu-api=auto because libmpv DRM cleanup can close(0).
                setOption("vo", "null")
            }
            setOption("hwdec", "no")
            setOption("force-window", "no")
        }

        override fun close() {
            val xid = trickplayWindowId
            trickplayWindowId = 0L
            if (xid != 0L && nativeBridgeLoaded) {
                runCatching { nativeDestroyTrickplayWindow(xid) }
            }
        }
    }

    @Volatile
    private var nativeBridgeLoaded = false

    @JvmStatic
    private external fun nativeInitGtkEarly()

    @JvmStatic
    private external fun nativeRememberXErrorHandler()

    @JvmStatic
    private external fun nativeRestoreXErrorHandler()

    @JvmStatic
    private external fun nativeCreateTrickplayWindow(): Long

    @JvmStatic
    private external fun nativeDestroyTrickplayWindow(windowId: Long)

    @JvmStatic
    private external fun nativeHidePlaybackWindow()

    override fun initPlatformEarly() {
        loadNativeLibraries(logStatus = false)
        if (nativeBridgeLoaded) {
            runCatching { nativeInitGtkEarly() }
        }
    }

    override fun loadNativeLibraries() {
        loadNativeLibraries(logStatus = true)
    }

    private fun loadNativeLibraries(logStatus: Boolean) {
        if (nativeBridgeLoaded) return
        try {
            val resourcesDir = System.getProperty("compose.application.resources.dir")
            val bundledBridge = resourcesDir?.let { File(it, "jni/libplayer_bridge.so") }
            if (bundledBridge?.isFile == true) {
                System.load(bundledBridge.absolutePath)
            } else {
                System.loadLibrary("player_bridge")
            }
            nativeBridgeLoaded = true
            if (logStatus) {
                AppLogger.i("Successfully loaded player_bridge native library")
            }
        } catch (e: Throwable) {
            nativeBridgeLoaded = false
            if (logStatus) {
                AppLogger.e("LinuxPlayerNativeHost", "Failed to load player_bridge native library: ${e.message}", e)
            }
        }
    }

    override fun onBeforeMpvInit() {
        if (nativeBridgeLoaded) {
            runCatching { nativeRememberXErrorHandler() }
        }
    }

    override fun onAfterMpvInit() {
        if (nativeBridgeLoaded) {
            runCatching { nativeRestoreXErrorHandler() }
        }
    }

    override fun onMpvDestroyed() {
        if (nativeBridgeLoaded) {
            runCatching { nativeRestoreXErrorHandler() }
        }
    }

    override fun hidePlaybackWindow(windowHandle: Long) {
        if (nativeBridgeLoaded) {
            runCatching { nativeHidePlaybackWindow() }
        }
    }

    override fun createTrickplaySurface(): TrickplayRenderSurface = LinuxX11TrickplaySurface()
}
