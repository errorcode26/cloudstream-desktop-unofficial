package com.lagradost.cloudstream3.desktop.os.linux.player

import java.util.concurrent.atomic.AtomicReference

/**
 * Native bridge to libmpv's OpenGL render API (mpv_render_context) using ping-pong double-buffered FBOs.
 * Compiled into libplayer_bridge.so on Linux so video renders directly into Skiko's active OpenGL context
 * with zero WebKitGTK snapshot readback or XWayland stacking overhead.
 */
internal object LinuxMpvGlBridge {
    private val frameCallback = AtomicReference<(() -> Unit)?>(null)

    fun ensureLoaded(): Boolean {
        if (!LinuxPlayerNativeHost.isOverlayBridgeAvailable) {
            LinuxPlayerNativeHost.loadNativeLibraries()
        }
        return LinuxPlayerNativeHost.isOverlayBridgeAvailable
    }

    fun setFrameCallback(cb: (() -> Unit)?) {
        frameCallback.set(cb)
    }

    @JvmStatic
    fun onMpvFrameAvailable() {
        frameCallback.get()?.invoke()
    }

    @JvmStatic external fun nativeInitRenderContext(mpvHandlePtr: Long, mpvLibPath: String?): Int
    @JvmStatic external fun nativeCreateAndAttachTexture(slot: Int, width: Int, height: Int): Int
    @JvmStatic external fun nativeDetachFbos()
    @JvmStatic external fun nativeRenderFrame(width: Int, height: Int, flipY: Boolean, forceRender: Boolean): Int
    @JvmStatic external fun nativeGetGlInfo(): String
    @JvmStatic external fun nativeDestroyRenderContext()
}
