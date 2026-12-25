package com.lagradost.cloudstream3.desktop.os.linux.player

import com.lagradost.cloudstream3.desktop.platform.player.MpvGlRenderBridge
import java.util.concurrent.atomic.AtomicReference

/**
 * Native bridge to libmpv's OpenGL render API (mpv_render_context) using ping-pong double-buffered FBOs.
 * Compiled into libplayer_bridge.so on Linux so video renders directly into Skiko's active OpenGL context
 * with zero WebKitGTK snapshot readback or XWayland stacking overhead.
 */
internal object LinuxMpvGlBridge : MpvGlRenderBridge {
    private val frameCallback = AtomicReference<(() -> Unit)?>(null)

    override fun ensureLoaded(): Boolean {
        if (!LinuxPlayerNativeHost.isOverlayBridgeAvailable) {
            LinuxPlayerNativeHost.loadNativeLibraries()
        }
        return LinuxPlayerNativeHost.isOverlayBridgeAvailable
    }

    override fun setFrameCallback(cb: (() -> Unit)?) {
        frameCallback.set(cb)
    }

    override fun withGlContext(displayPtr: Long, drawable: Long, glxCtxPtrPtr: Long, block: () -> Unit): Boolean {
        val token = nativePushGlxContext(displayPtr, drawable, glxCtxPtrPtr)
        if (token == 0L) return false
        try {
            block()
            return true
        } finally {
            nativePopGlxContext(token)
        }
    }

    override fun initRenderContext(mpvHandlePtr: Long, mpvLibPath: String?): Int =
        nativeInitRenderContext(mpvHandlePtr, mpvLibPath)

    override fun createAndAttachTexture(slot: Int, width: Int, height: Int): Int =
        nativeCreateAndAttachTexture(slot, width, height)

    override fun detachFbos() = nativeDetachFbos()

    override fun renderFrame(width: Int, height: Int, flipY: Boolean, forceRender: Boolean): Int =
        nativeRenderFrame(width, height, flipY, forceRender)

    override fun getGlInfo(): String = nativeGetGlInfo()

    override fun destroyRenderContext() = nativeDestroyRenderContext()

    @JvmStatic
    fun onMpvFrameAvailable() {
        frameCallback.get()?.invoke()
    }

    @JvmStatic external fun nativePushGlxContext(displayPtr: Long, drawable: Long, glxCtxPtrPtr: Long): Long
    @JvmStatic external fun nativePopGlxContext(token: Long)
    @JvmStatic external fun nativeInitRenderContext(mpvHandlePtr: Long, mpvLibPath: String?): Int
    @JvmStatic external fun nativeCreateAndAttachTexture(slot: Int, width: Int, height: Int): Int
    @JvmStatic external fun nativeDetachFbos()
    @JvmStatic external fun nativeRenderFrame(width: Int, height: Int, flipY: Boolean, forceRender: Boolean): Int
    @JvmStatic external fun nativeGetGlInfo(): String
    @JvmStatic external fun nativeDestroyRenderContext()
}
