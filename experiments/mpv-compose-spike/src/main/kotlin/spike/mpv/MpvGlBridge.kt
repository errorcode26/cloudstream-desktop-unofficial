package spike.mpv

import java.util.concurrent.atomic.AtomicReference

object MpvGlBridge {
    private val frameCallback = AtomicReference<(() -> Unit)?>(null)

    @Volatile
    var loaded: Boolean = false
        private set

    fun ensureLoaded() {
        if (loaded) return
        System.loadLibrary("mpv_gl_spike")
        loaded = true
    }

    fun setFrameCallback(cb: (() -> Unit)?) {
        frameCallback.set(cb)
    }

    @JvmStatic
    fun onMpvFrameAvailable() {
        frameCallback.get()?.invoke()
    }

    @JvmStatic external fun nativeInitMpv(hwdec: String): Int
    @JvmStatic external fun nativeInitGlRenderContext(): Int
    @JvmStatic external fun nativeCreateAndAttachTexture(slot: Int, width: Int, height: Int): Int
    @JvmStatic external fun nativeDetachFbos()
    @JvmStatic external fun nativeRenderFrame(width: Int, height: Int, flipY: Boolean, forceRender: Boolean, useFinish: Boolean): Int
    @JvmStatic external fun nativeLoadUrl(url: String)
    @JvmStatic external fun nativeCommandString(cmd: String)
    @JvmStatic external fun nativeSetPropertyString(name: String, value: String)
    @JvmStatic external fun nativeGetDouble(prop: String, fallback: Double): Double
    @JvmStatic external fun nativeGetLong(prop: String, fallback: Long): Long
    @JvmStatic external fun nativeGetFlag(prop: String, fallback: Boolean): Boolean
    @JvmStatic external fun nativeGetString(prop: String): String?
    @JvmStatic external fun nativeGetGlInfo(): String
    @JvmStatic external fun nativeDrainEvents()
    @JvmStatic external fun nativeDestroy()
}
