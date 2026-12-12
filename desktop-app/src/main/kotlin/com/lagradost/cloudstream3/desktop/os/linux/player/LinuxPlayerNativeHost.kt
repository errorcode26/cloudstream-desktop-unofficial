package com.lagradost.cloudstream3.desktop.os.linux.player

import com.lagradost.cloudstream3.desktop.platform.player.PlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.player.TrickplayRenderSurface
import com.lagradost.common.logging.AppLogger
import java.io.File

internal object LinuxPlayerNativeHost : PlayerNativeHost {
    private object LinuxHeadlessTrickplaySurface : TrickplayRenderSurface {
        override fun configureMpv(setOption: (key: String, value: String) -> Unit) {
            setOption("vo", "gpu")
            setOption("gpu-api", "auto")
            setOption("force-window", "no")
        }

        override fun close() = Unit
    }

    override fun loadNativeLibraries() {
        try {
            val resourcesDir = System.getProperty("compose.application.resources.dir")
            val bundledBridge = resourcesDir?.let { File(it, "jni/libplayer_bridge.so") }
            if (bundledBridge?.isFile == true) {
                System.load(bundledBridge.absolutePath)
            } else {
                System.loadLibrary("player_bridge")
            }
            AppLogger.i("Successfully loaded player_bridge native library")
        } catch (e: Throwable) {
            AppLogger.d("LinuxPlayerNativeHost", "Optional player_bridge native library not loaded: ${e.message}")
        }
    }

    override fun hidePlaybackWindow(windowHandle: Long) = Unit

    override fun createTrickplaySurface(): TrickplayRenderSurface = LinuxHeadlessTrickplaySurface
}
