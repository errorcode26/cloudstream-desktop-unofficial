package com.lagradost.cloudstream3.desktop.platform.player

import com.lagradost.cloudstream3.desktop.platform.PlatformBackendRegistry
import java.io.Closeable

interface TrickplayRenderSurface : Closeable {
    fun configureMpv(setOption: (key: String, value: String) -> Unit)
}

interface PlayerNativeHost {
    fun loadNativeLibraries()
    fun initPlatformEarly() = Unit
    fun onBeforeMpvInit() = Unit
    fun onAfterMpvInit() = Unit
    fun onMpvDestroyed() = Unit
    fun hidePlaybackWindow(windowHandle: Long)
    fun createTrickplaySurface(): TrickplayRenderSurface
}

internal object DefaultPlayerNativeHost : PlayerNativeHost {
    private object HeadlessSurface : TrickplayRenderSurface {
        override fun configureMpv(setOption: (key: String, value: String) -> Unit) {
            setOption("vo", "gpu")
            setOption("force-window", "no")
        }

        override fun close() = Unit
    }

    override fun loadNativeLibraries() {
        runCatching { System.loadLibrary("player_bridge") }
    }

    override fun hidePlaybackWindow(windowHandle: Long) = Unit

    override fun createTrickplaySurface(): TrickplayRenderSurface = HeadlessSurface
}

object DesktopPlayerNativeHost {
    @Volatile
    var current: PlayerNativeHost =
        PlatformBackendRegistry.activeProvider?.createPlayerNativeHost() ?: DefaultPlayerNativeHost
}
