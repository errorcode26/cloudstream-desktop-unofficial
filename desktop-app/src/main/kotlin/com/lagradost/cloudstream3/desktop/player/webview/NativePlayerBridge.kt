package com.lagradost.cloudstream3.desktop.player.webview

import com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost
import com.lagradost.common.logging.AppLogger
import java.util.concurrent.Executors

object NativePlayerBridge {
    private val lifecycle = WebViewSessionLifecycle(
        executor = Executors.newSingleThreadExecutor { task ->
            Thread(task, "cs3-webview-lifecycle").apply { isDaemon = true }
        },
        initialize = ::initWebView,
        destroy = {
            try {
                destroyWebView()
            } catch (failure: Throwable) {
                AppLogger.e("NativePlayerBridge: Exception during native teardown", failure)
            }
        },
    )

    internal fun newSession() = lifecycle.Session()

    init {
        DesktopPlayerNativeHost.current.loadNativeLibraries()
    }

    /**
     * Initializes the native child window.
     * @param hostHwnd The HWND of the AWT Canvas.
     * @return The HWND of the new child window, or 0 if failed.
     */
    private external fun initWebView(hostHwnd: Long, width: Int, height: Int): Long

    /**
     * Resizes the native child window.
     */
    external fun resizeWebView(width: Int, height: Int)

    internal fun hidePlaybackWindow(window: Long) {
        DesktopPlayerNativeHost.current.hidePlaybackWindow(window)
    }

    /**
     * Sets the WebView2 zoom factor to dynamically scale HTML UI elements.
     */
    external fun setZoomFactor(zoom: Double)

    /**
     * Synchronizes in-app UI scale with WebView2.
     */
    fun syncUiScale(scale: Float) {
        try {
            setZoomFactor(scale.toDouble().coerceIn(0.5, 3.0))
        } catch (t: Throwable) {
            AppLogger.w("Failed to sync zoom factor to WebView: ${t.message}")
        }
    }

    /**
     * Resolves physical pixel dimensions of an AWT component by applying display DPI scaling transform.
     */
    fun getPhysicalDimensions(component: java.awt.Component): Pair<Int, Int> {
        if (component.width <= 0 || component.height <= 0) return 0 to 0
        val transform = component.graphicsConfiguration?.defaultTransform
            ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice?.defaultConfiguration?.defaultTransform
        val scaleX = transform?.scaleX ?: 1.0
        val scaleY = transform?.scaleY ?: 1.0
        val pWidth = Math.round(component.width * scaleX).toInt().coerceAtLeast(1)
        val pHeight = Math.round(component.height * scaleY).toInt().coerceAtLeast(1)
        return pWidth to pHeight
    }

    /**
     * Resizes the native child window using physical pixel dimensions derived from the component's DPI scale.
     */
    fun resizeWebViewForComponent(component: java.awt.Component) {
        val (pWidth, pHeight) = getPhysicalDimensions(component)
        if (pWidth > 0 && pHeight > 0) {
            resizeWebView(pWidth, pHeight)
        }
    }

    /**
     * Enables or disables true borderless fullscreen on the native window.
     * Uses per-window state tracking (thread-safe).
     */
    @JvmStatic
    external fun setFullscreen(hwnd: Long, fullscreen: Boolean, x: Int, y: Int, width: Int, height: Int)

    /**
     * Applies PiP-specific native window handling. Windows suppresses DPI-driven
     * resizing, and Linux updates X11 window decorations and overlay stacking.
     */
    @JvmStatic
    external fun setPipSubclass(hwnd: Long, enable: Boolean)

    /**
     * Applies DWM window chrome: dark mode title bar and optional caption/border/text colours.
     * No-op on Windows versions that don't support these DWM attributes.
     */
    @JvmStatic
    external fun applyWindowChrome(hwnd: Long, darkMode: Boolean, captionColorRgb: Int, borderColorRgb: Int, textColorRgb: Int)

    /**
     * Destroys the native child window.
     */
    private external fun destroyWebView()

    /**
     * Forces OS focus onto the WebView container so keyboard events route properly.
     */
    external fun focusWebView()

    /**
     * Sends a JSON state string to the WebView.
     */
    external fun executeScript(script: String)

    /**
     * Posts a JSON message directly to the WebView2 control using postWebMessageAsJson.
     */
    external fun postMessage(json: String)

    fun safePostMessage(json: String) {
        try {
            postMessage(json)
        } catch (_: Throwable) {
        }
    }

    /**
     * Posts a JSON message directly to the WebView2 control using postWebMessageAsJson.
     */
    external fun notifyThemeChange(isDarkMode: Boolean)

    fun loadPlayerUiResource(path: String): String {
        val devFile = java.io.File("desktop-app/src/main/resources$path").takeIf { it.exists() } ?: java.io.File("src/main/resources$path").takeIf { it.exists() }
        if (devFile != null) {
            val content = runCatching { devFile.readText(Charsets.UTF_8) }.getOrNull()
            if (!content.isNullOrEmpty()) return content
        }
        return NativePlayerBridge::class.java.getResourceAsStream(path)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
    }

    /**
     * Navigates the WebView to a specific URL (like file:///...)
     */
    external fun loadUrl(url: String)

    /**
     * Starts a direct C++ sync timer for mpv properties (bypassing Kotlin loop overhead).
     */
    external fun startMpvSync(mpvHandle: Long)

    /**
     * Stops the direct C++ sync timer before destroying the mpv handle to prevent dangling pointer crashes.
     */
    external fun stopMpvSync(mpvHandle: Long)

    /**
     * Opens the WebView devtools.
     */
    external fun openDevTools()

    /**
     * Registers a listener to receive events from the WebView JS bridge.
     */
    external fun setEventListener(listener: NativePlayerEventListener?)

    interface NativePlayerEventListener {
        fun onPlayerEvent(type: String, value: String)
    }
}
