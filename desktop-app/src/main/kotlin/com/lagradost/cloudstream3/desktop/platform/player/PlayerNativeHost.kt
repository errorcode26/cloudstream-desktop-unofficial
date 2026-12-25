package com.lagradost.cloudstream3.desktop.platform.player

import com.lagradost.cloudstream3.desktop.platform.PlatformBackendRegistry
import java.io.Closeable

data class PlayerRuntimeDependency(
    val name: String,
    val isAvailable: Boolean,
    val detail: String,
    val installHint: String? = null,
)

data class PlayerRuntimeDiagnostics(
    val summary: String,
    val dependencies: List<PlayerRuntimeDependency>,
) {
    val hasMissingDependencies: Boolean
        get() = dependencies.any { !it.isAvailable }
}

interface TrickplayRenderSurface : Closeable {
    fun configureMpv(setOption: (key: String, value: String) -> Unit)
}

interface MpvGlRenderBridge {
    fun ensureLoaded(): Boolean
    fun setFrameCallback(cb: (() -> Unit)?)
    fun withGlContext(displayPtr: Long, drawable: Long, glxCtxPtrPtr: Long, block: () -> Unit): Boolean {
        block()
        return true
    }
    fun initRenderContext(mpvHandlePtr: Long, mpvLibPath: String?): Int
    fun createAndAttachTexture(slot: Int, width: Int, height: Int): Int
    fun detachFbos()
    fun renderFrame(width: Int, height: Int, flipY: Boolean, forceRender: Boolean): Int
    fun getGlInfo(): String
    fun destroyRenderContext()
}

interface PlayerNativeHost {
    val isOverlayBridgeAvailable: Boolean
        get() = true
    val overlayBridgeError: String?
        get() = null
    val glRenderBridge: MpvGlRenderBridge?
        get() = null

    fun loadNativeLibraries()
    fun initPlatformEarly() = Unit
    fun warmupOverlay() = Unit
    fun shutdownOverlayWarmup() = Unit
    fun onMpvCommandReply(replyUserdata: Long) = Unit
    fun onBeforeMpvInit() = Unit
    fun onAfterMpvInit() = Unit
    fun onMpvDestroyed() = Unit
    fun tryRecoverMpvDependencies(candidateDirs: List<java.io.File>): Boolean = false
    fun diagnoseMpvLoadError(rawError: String?): String? = null
    fun hidePlaybackWindow(windowHandle: Long)
    fun createTrickplaySurface(): TrickplayRenderSurface
    fun inspectRuntimeDiagnostics(): PlayerRuntimeDiagnostics =
        PlayerRuntimeDiagnostics(summary = "All required playback runtimes available.", dependencies = emptyList())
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
