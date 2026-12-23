package com.lagradost.cloudstream3.desktop.player

import com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost
import com.lagradost.cloudstream3.desktop.player.webview.NativePlayerBridge
import com.sun.jna.NativeLong
import com.sun.jna.platform.unix.X11
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.NativeLongByReference
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@Tag("native")
class NativePlayerAndBridgeSmokeTest {

    @Test
    fun `NativePlayerBridge loads Windows DLLs and resolves JNI exports`() {
        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        Assumptions.assumeTrue(isWindows, "Native Windows JNI test requires Windows.")

        try {
            NativePlayerBridge.setPipSubclass(0L, false)
            NativePlayerBridge.setZoomFactor(1.25)
            NativePlayerBridge.stopMpvSync(0L)
        } catch (err: UnsatisfiedLinkError) {
            fail("player_bridge.dll / WebView2Loader.dll failed JNI resolution: ${err.message}", err)
        }

        val html = NativePlayerBridge.loadPlayerUiResource("/player-ui/player.html")
        assertTrue(html.isNotBlank(), "Player HTML resource should load cleanly")

        val canvas = java.awt.Canvas().apply { setSize(320, 180) }
        val (physW, physH) = NativePlayerBridge.getPhysicalDimensions(canvas)
        assertTrue(physW >= 320 && physH >= 180, "Expected scaled dimensions >= 320x180, got ${physW}x${physH}")
    }

    @Test
    fun `NativePlayerBridge loads Linux player_bridge and verifies WebKitGTK overlay diagnostics`() {
        val os = System.getProperty("os.name").lowercase()
        val isLinux = os.contains("nux") || os.contains("nix")
        Assumptions.assumeTrue(isLinux, "Native Linux JNI test requires Linux.")

        val nativeHost = DesktopPlayerNativeHost.current
        nativeHost.initPlatformEarly()
        assertTrue(
            nativeHost.isOverlayBridgeAvailable,
            "libplayer_bridge.so failed to load: ${nativeHost.overlayBridgeError}",
        )

        try {
            nativeHost.warmupOverlay()
            nativeHost.onBeforeMpvInit()
            NativePlayerBridge.setZoomFactor(1.25)
            NativePlayerBridge.stopMpvSync(0L)
        } catch (err: UnsatisfiedLinkError) {
            fail("libplayer_bridge.so failed JNI resolution: ${err.message}", err)
        }

        val diagnostics = nativeHost.inspectRuntimeDiagnostics()
        val bridgeDep = diagnostics.dependencies.firstOrNull { it.name.contains("Overlay Bridge") }
        assertNotNull(bridgeDep, "Expected Player UI Overlay Bridge diagnostic entry")
        assertTrue(bridgeDep!!.isAvailable, "Expected Overlay Bridge available: ${bridgeDep.detail}")

        val displayDep = diagnostics.dependencies.firstOrNull { it.name.contains("Display Server") }
        Assumptions.assumeTrue(
            displayDep?.isAvailable == true && !java.awt.GraphicsEnvironment.isHeadless(),
            "Skipping live X11 WebKitGTK mount probe without active X11/XWayland DISPLAY: ${displayDep?.detail}",
        )

        lateinit var frame: java.awt.Frame
        lateinit var canvas: java.awt.Canvas
        javax.swing.SwingUtilities.invokeAndWait {
            canvas = java.awt.Canvas().apply {
                setSize(320, 180)
                preferredSize = java.awt.Dimension(320, 180)
            }
            frame = java.awt.Frame("CS3-Linux-Bridge-Smoke").apply {
                layout = java.awt.BorderLayout()
                add(canvas, java.awt.BorderLayout.CENTER)
                pack()
                isVisible = true
            }
        }

        val session = NativePlayerBridge.newSession()
        val readyLatch = CountDownLatch(1)
        val rendererFailure = java.util.concurrent.atomic.AtomicReference<String?>(null)
        var videoXid = 0L
        try {
            val wid = com.sun.jna.Native.getComponentID(canvas)
            assertTrue(wid != 0L, "Expected realized AWT Canvas XID on X11")
            videoXid = runBlocking { session.awaitWindow(wid, 320, 180) }
            assertTrue(
                videoXid != 0L,
                "WebKitGTK overlay initWebView returned 0: ${nativeHost.overlayBridgeError ?: diagnostics.summary}",
            )
            assertNull(
                nativeHost.overlayBridgeError,
                "Unexpected overlay diagnostic after initWebView: ${nativeHost.overlayBridgeError}",
            )

            val leakedOverlayActive = java.util.concurrent.atomic.AtomicBoolean(false)
            val leakedOverlayDirty = java.util.concurrent.atomic.AtomicBoolean(false)
            val leakedCursorState = java.util.concurrent.atomic.AtomicBoolean(false)
            NativePlayerBridge.setEventListener(object : NativePlayerBridge.NativePlayerEventListener {
                override fun onPlayerEvent(type: String, value: String) {
                    if (type == "message") {
                        if (value.contains("\"overlay_active\"")) {
                            leakedOverlayActive.set(true)
                        } else if (value.contains("\"overlay_dirty\"")) {
                            leakedOverlayDirty.set(true)
                        } else if (value.contains("\"cursor_state\"")) {
                            leakedCursorState.set(true)
                        } else if (value.contains("\"ui_ready\"") || value.contains("\"presentation_ready\"")) {
                            readyLatch.countDown()
                        } else if (value.contains("\"player_renderer_exited\"")) {
                            rendererFailure.set(value)
                            readyLatch.countDown()
                        }
                    }
                }
            })

            val html = NativePlayerBridge.loadPlayerUiResource("/player-ui/player.html")
            assertTrue(html.isNotBlank(), "Player HTML resource should load cleanly")
            NativePlayerBridge.loadUrl("data:text/html;charset=utf-8,<html><body style='background:transparent'><div style='width:32px;height:32px;background:#ffffff'></div></body></html>")
            NativePlayerBridge.setZoomFactor(1.5)
            NativePlayerBridge.resizeWebView(2560, 1440)
            NativePlayerBridge.resizeWebView(480, 270)
            NativePlayerBridge.executeScript(
                "window.chrome && window.chrome.webview && (" +
                    "window.chrome.webview.postMessage(JSON.stringify({type:'cursor_state',value:'pointer'}))," +
                    "window.chrome.webview.postMessage(JSON.stringify({type:'cursor_state',value:'none'}))," +
                    "window.chrome.webview.postMessage(JSON.stringify({type:'cursor_state',value:'default'}))," +
                    "window.chrome.webview.postMessage(JSON.stringify({type:'overlay_dirty'}))," +
                    "window.chrome.webview.postMessage(JSON.stringify({type:'overlay_active',value:'false'}))," +
                    "window.chrome.webview.postMessage(JSON.stringify({type:'overlay_active',value:'true'}))," +
                    "window.chrome.webview.postMessage(JSON.stringify({type:'presentation_painted'}))," +
                    "window.chrome.webview.postMessage(JSON.stringify({type:'ui_ready'}))" +
                    ");",
            )
            assertTrue(readyLatch.await(5, TimeUnit.SECONDS), "Timed out waiting for WebKitGTK shim ui_ready message")
            assertNull(rendererFailure.get(), "WebKitGTK renderer failed unexpectedly: ${rendererFailure.get()}")
            assertFalse(leakedOverlayActive.get(), "overlay_active hint must be consumed natively on Linux")
            assertFalse(leakedOverlayDirty.get(), "overlay_dirty hint must be consumed natively on Linux")
            assertFalse(leakedCursorState.get(), "cursor_state hint must be consumed natively on Linux")

            if (com.lagradost.cloudstream3.desktop.platform.DesktopPlatformWindow.backend.supportsOverlayShield) {
                val darkArtwork = java.awt.image.BufferedImage(320, 180, java.awt.image.BufferedImage.TYPE_INT_RGB).apply {
                    val g = createGraphics()
                    g.color = java.awt.Color(16, 18, 24)
                    g.fillRect(0, 0, width, height)
                    g.dispose()
                }
                lateinit var shield: java.awt.Window
                javax.swing.SwingUtilities.invokeAndWait {
                    shield = com.lagradost.cloudstream3.desktop.platform.DesktopPlatformWindow.backend
                        .showOverlayShield(frame, darkArtwork)
                        ?: error("Expected non-null Linux X11 overlay shield on live frame")
                }
                javax.swing.SwingUtilities.invokeAndWait { shield.dispose() }
            }

            val roundTripLatch = CountDownLatch(1)
            val roundTripValue = java.util.concurrent.atomic.AtomicReference<String?>(null)
            NativePlayerBridge.setEventListener(object : NativePlayerBridge.NativePlayerEventListener {
                override fun onPlayerEvent(type: String, value: String) {
                    if (type == "message" && value.contains("clientLog")) {
                        roundTripValue.set(value)
                        roundTripLatch.countDown()
                    }
                }
            })
            NativePlayerBridge.executeScript(
                "window.chrome.webview.addEventListener('message', function(e){" +
                    "if(e && e.data && e.data.type === 'bridge_ping'){" +
                    "window.chrome.webview.postMessage(JSON.stringify({type:'clientLog',message:e.data.msg}));" +
                    "}" +
                    "});",
            )
            NativePlayerBridge.postMessage("{\"type\":\"bridge_ping\",\"msg\":\"ok\u2028\u2029\"}")
            assertTrue(roundTripLatch.await(3, TimeUnit.SECONDS), "Timed out waiting for direct JSON postMessage roundtrip")
            assertTrue(roundTripValue.get()?.contains("ok\u2028\u2029") == true)

            if (MpvLibrary.isAvailable) {
                val prevDataDir = System.getProperty("cloudstream.data.dir")
                val tempDataDir = java.nio.file.Files.createTempDirectory("cs3_linux_mpv_bridge_").toFile()
                System.setProperty("cloudstream.data.dir", tempDataDir.absolutePath)
                val mpvError = java.util.concurrent.atomic.AtomicReference<String?>(null)
                val engine = DesktopMpvEngine(
                    scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO),
                    onPlaybackError = { mpvError.set(it) },
                )
                try {
                    val handle = engine.createAndInitialize(videoXid, 320, 180)
                    assertNotNull(
                        handle,
                        "DesktopMpvEngine failed on realized Linux X11 videoXid: ${mpvError.get() ?: nativeHost.overlayBridgeError}",
                    )
                    val stateUpdateLatch = CountDownLatch(1)
                    val statsUpdateLatch = CountDownLatch(1)
                    val syncListenerReady = CountDownLatch(1)
                    NativePlayerBridge.setEventListener(object : NativePlayerBridge.NativePlayerEventListener {
                        override fun onPlayerEvent(type: String, value: String) {
                            if (type == "message" && value.contains("clientLog")) {
                                if (value.contains("native_state_received")) stateUpdateLatch.countDown()
                                if (value.contains("native_stats_received")) statsUpdateLatch.countDown()
                                if (value.contains("native_sync_listener_ready")) syncListenerReady.countDown()
                            }
                        }
                    })
                    NativePlayerBridge.executeScript(
                        "window.chrome.webview.addEventListener('message', function(e) {" +
                            "if (e.data && e.data.type === 'state_update') {" +
                            "window.chrome.webview.postMessage(JSON.stringify({type:'clientLog',message:'native_state_received'}));" +
                            "} else if (e.data && e.data.type === 'stats_update') {" +
                            "window.chrome.webview.postMessage(JSON.stringify({type:'clientLog',message:'native_stats_received'}));" +
                            "}}); window.chrome.webview.postMessage(JSON.stringify({type:'toggleStats'}));" +
                            "window.chrome.webview.postMessage(JSON.stringify({type:'clientLog',message:'native_sync_listener_ready'}));",
                    )
                    assertTrue(syncListenerReady.await(3, TimeUnit.SECONDS), "Native sync listener was not installed")
                    NativePlayerBridge.startMpvSync(com.sun.jna.Pointer.nativeValue(handle!!))
                    try {
                        assertTrue(stateUpdateLatch.await(3, TimeUnit.SECONDS), "Missing async native playback state")
                        assertTrue(statsUpdateLatch.await(3, TimeUnit.SECONDS), "Missing async native playback statistics")
                    } finally {
                        NativePlayerBridge.executeScript("window.chrome.webview.postMessage(JSON.stringify({type:'toggleStats'}));")
                    }
                    assertNull(
                        nativeHost.overlayBridgeError,
                        "Unexpected overlay diagnostic with active libmpv handle: ${nativeHost.overlayBridgeError}",
                    )
                } finally {
                    val destroyLatch = CountDownLatch(1)
                    engine.destroy { destroyLatch.countDown() }
                    destroyLatch.await(4, TimeUnit.SECONDS)
                    if (prevDataDir != null) {
                        System.setProperty("cloudstream.data.dir", prevDataDir)
                    } else {
                        System.clearProperty("cloudstream.data.dir")
                    }
                    tempDataDir.deleteRecursively()
                }
            }
        } finally {
            if (videoXid != 0L) {
                val closeLatch = CountDownLatch(1)
                session.close { closeLatch.countDown() }
                closeLatch.await(3, TimeUnit.SECONDS)
            } else {
                session.close()
            }
            NativePlayerBridge.setEventListener(null)
            nativeHost.shutdownOverlayWarmup()
            javax.swing.SwingUtilities.invokeAndWait { frame.dispose() }
        }
    }

    @Test
    fun `Linux picture in picture resizes the existing player and restores its window`() {
        val os = System.getProperty("os.name").lowercase()
        Assumptions.assumeTrue(os.contains("nux") || os.contains("nix"))
        Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless())
        val nativeHost = DesktopPlayerNativeHost.current
        nativeHost.initPlatformEarly()
        assertTrue(nativeHost.isOverlayBridgeAvailable, nativeHost.overlayBridgeError)

        lateinit var frame: javax.swing.JFrame
        lateinit var canvas: java.awt.Canvas
        javax.swing.SwingUtilities.invokeAndWait {
            canvas = java.awt.Canvas()
            frame = javax.swing.JFrame("CS3-PiP-Smoke").apply {
                add(canvas)
                minimumSize = java.awt.Dimension(280, 180)
                setBounds(40, 40, 800, 450)
                isVisible = true
            }
        }

        fun waitForWindow(condition: () -> Boolean): Boolean {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
            while (System.nanoTime() < deadline) {
                var matches = false
                javax.swing.SwingUtilities.invokeAndWait { matches = condition() }
                if (matches) return true
                Thread.sleep(25)
            }
            return false
        }

        val backend = com.lagradost.cloudstream3.desktop.platform.DesktopPlatformWindow.backend
        val session = NativePlayerBridge.newSession()
        var videoXid = 0L
        try {
            val canvasXid = com.sun.jna.Native.getComponentID(canvas)
            videoXid = runBlocking { session.awaitWindow(canvasXid, canvas.width, canvas.height) }
            assertTrue(videoXid != 0L, "Expected native playback surface")
            val originalBounds = frame.bounds
            val originalAlwaysOnTop = frame.isAlwaysOnTop
            fun enterPip() {
                javax.swing.SwingUtilities.invokeAndWait { backend.setNativePipMode(frame, true) }
                assertTrue(waitForWindow { canvas.width == 400 && canvas.height == 225 },
                    "PiP should have a 400x225 borderless video canvas, got ${canvas.width}x${canvas.height}")
                assertTrue(frame.isAlwaysOnTop, "PiP should stay above other windows")
                assertEquals(canvasXid, com.sun.jna.Native.getComponentID(canvas), "PiP must preserve the video canvas peer")
            }

            enterPip()
            javax.swing.SwingUtilities.invokeAndWait { backend.setNativePipMode(frame, false) }
            assertTrue(waitForWindow { frame.bounds == originalBounds }, "PiP should restore the previous window bounds")
            assertEquals(originalAlwaysOnTop, frame.isAlwaysOnTop)

            if (java.awt.Toolkit.getDefaultToolkit().isFrameStateSupported(java.awt.Frame.MAXIMIZED_BOTH)) {
                javax.swing.SwingUtilities.invokeAndWait { frame.extendedState = java.awt.Frame.MAXIMIZED_BOTH }
                if (waitForWindow { frame.extendedState == java.awt.Frame.MAXIMIZED_BOTH && canvas.width > originalBounds.width }) {
                    enterPip()
                    javax.swing.SwingUtilities.invokeAndWait { backend.setNativePipMode(frame, false) }
                    assertTrue(waitForWindow { frame.extendedState == java.awt.Frame.MAXIMIZED_BOTH && canvas.width > originalBounds.width },
                        "PiP should restore maximized playback")
                }
                javax.swing.SwingUtilities.invokeAndWait { frame.extendedState = java.awt.Frame.NORMAL }
            }

            val device = frame.graphicsConfiguration.device
            if (device.isFullScreenSupported) {
                javax.swing.SwingUtilities.invokeAndWait { device.fullScreenWindow = frame }
                assertTrue(waitForWindow { canvas.width == frame.graphicsConfiguration.bounds.width }, "Expected fullscreen playback")
                enterPip()
                assertNull(device.fullScreenWindow, "PiP must release exclusive fullscreen")
                javax.swing.SwingUtilities.invokeAndWait { backend.setNativePipMode(frame, false) }
                assertTrue(waitForWindow { device.fullScreenWindow === frame && canvas.width == frame.graphicsConfiguration.bounds.width },
                    "PiP should restore fullscreen playback")
            }
        } finally {
            javax.swing.SwingUtilities.invokeAndWait {
                backend.setNativePipMode(frame, false)
                val device = frame.graphicsConfiguration.device
                if (device.fullScreenWindow === frame) device.fullScreenWindow = null
            }
            if (videoXid != 0L) {
                val closeLatch = CountDownLatch(1)
                session.close { closeLatch.countDown() }
                closeLatch.await(3, TimeUnit.SECONDS)
            } else {
                session.close()
            }
            nativeHost.shutdownOverlayWarmup()
            javax.swing.SwingUtilities.invokeAndWait { frame.dispose() }
        }
    }

    @Test
    fun `Linux direct overlay matches the canvas across fullscreen transitions on both monitors`() {
        Assumptions.assumeTrue(System.getProperty("os.name").lowercase().contains("linux"))
        Assumptions.assumeTrue(System.getenv("CS3_LINUX_OVERLAY_MODE") == "direct")
        Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless())
        val devices = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
        Assumptions.assumeTrue(devices.size >= 2, "Requires two displays to exercise monitor changes")
        Assumptions.assumeTrue(devices.all { it.isFullScreenSupported })
        val nativeHost = DesktopPlayerNativeHost.current
        nativeHost.initPlatformEarly()
        assertTrue(nativeHost.isOverlayBridgeAvailable, nativeHost.overlayBridgeError)

        val x11 = X11.INSTANCE
        val display = x11.XOpenDisplay(null)
        assertNotNull(display)
        val root = x11.XDefaultRootWindow(display)
        fun windowIds(window: X11.Window, property: String): List<Long> {
            val count = NativeLongByReference()
            val data = PointerByReference()
            val format = IntByReference()
            x11.XGetWindowProperty(
                display, window, x11.XInternAtom(display, property, false), NativeLong(0), NativeLong(1024),
                false, X11.XA_WINDOW, X11.AtomByReference(), format, count, NativeLongByReference(), data,
            )
            val ptr = data.value ?: return emptyList()
            return try {
                if (format.value == 32) List(count.value.toInt()) { ptr.getNativeLong(it.toLong() * NativeLong.SIZE).toLong() }
                else emptyList()
            } finally {
                x11.XFree(ptr)
            }
        }
        fun bounds(window: X11.Window): java.awt.Rectangle? {
            val attrs = X11.XWindowAttributes()
            if (x11.XGetWindowAttributes(display, window, attrs) == 0 || attrs.map_state != X11.IsViewable) return null
            val x = IntByReference()
            val y = IntByReference()
            if (!x11.XTranslateCoordinates(display, window, root, 0, 0, x, y, X11.WindowByReference())) return null
            return java.awt.Rectangle(x.value, y.value, attrs.width, attrs.height)
        }
        fun waitFor(condition: () -> Boolean): Boolean {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            var consecutiveMatches = 0
            while (System.nanoTime() < deadline) {
                consecutiveMatches = if (condition()) consecutiveMatches + 1 else 0
                if (consecutiveMatches >= 5) return true
                Thread.sleep(25)
            }
            return false
        }

        lateinit var frame: javax.swing.JFrame
        lateinit var canvas: java.awt.Canvas
        javax.swing.SwingUtilities.invokeAndWait {
            canvas = java.awt.Canvas()
            frame = javax.swing.JFrame("CS3-Monitor-Fullscreen-Smoke").apply {
                add(canvas)
                setBounds(devices[0].defaultConfiguration.bounds.x + 40, devices[0].defaultConfiguration.bounds.y + 40, 600, 380)
                isVisible = true
            }
        }
        val backend = com.lagradost.cloudstream3.desktop.platform.DesktopPlatformWindow.backend
        val session = NativePlayerBridge.newSession()
        try {
            val owner = com.sun.jna.Native.getComponentID(frame)
            val canvasWindow = X11.Window(com.sun.jna.Native.getComponentID(canvas))
            val video = runBlocking { session.awaitWindow(canvasWindow.toLong(), canvas.width, canvas.height) }
            assertTrue(video != 0L)
            NativePlayerBridge.loadUrl("data:text/html;charset=utf-8,<html><body>Fullscreen geometry probe</body></html>")
            var overlay: X11.Window? = null
            assertTrue(waitFor {
                overlay = windowIds(root, "_NET_CLIENT_LIST").map { X11.Window(it) }.firstOrNull {
                    windowIds(it, "WM_TRANSIENT_FOR").contains(owner)
                }
                overlay != null
            }, "Expected a managed direct overlay transient")
            val overlayWindow = checkNotNull(overlay)
            fun geometryMatches(): Boolean {
                val expected = bounds(canvasWindow) ?: return false
                return bounds(overlayWindow) == expected && bounds(X11.Window(video)) == expected
            }
            for (device in devices) {
                val monitor = device.defaultConfiguration.bounds
                val requestedBounds = java.awt.Rectangle(monitor.x + 40, monitor.y + 40, 600, 380)
                javax.swing.SwingUtilities.invokeAndWait {
                    frame.extendedState = java.awt.Frame.NORMAL
                    frame.bounds = requestedBounds
                }
                assertTrue(waitFor {
                    frame.graphicsConfiguration.device == device && frame.width == requestedBounds.width &&
                        frame.height == requestedBounds.height && geometryMatches()
                }, "Window and overlay must align on ${device.getIDstring()}; frame=${frame.bounds}, canvas=${bounds(canvasWindow)}, overlay=${bounds(overlayWindow)}")
                val originalBounds = frame.bounds
                javax.swing.SwingUtilities.invokeAndWait { backend.enterFullscreen(frame) }
                assertTrue(waitFor {
                    device.fullScreenWindow === frame && canvas.width == monitor.width && canvas.height == monitor.height && geometryMatches()
                }, "Fullscreen overlay must cover the entire video on ${device.getIDstring()}")
                javax.swing.SwingUtilities.invokeAndWait { backend.exitFullscreen(frame) }
                assertTrue(waitFor {
                    devices.none { it.fullScreenWindow === frame } && frame.bounds == originalBounds && geometryMatches()
                }, "Windowed mode must restore its bounds and align the overlay on ${device.getIDstring()}")
            }
        } finally {
            javax.swing.SwingUtilities.invokeAndWait { backend.exitFullscreen(frame) }
            val closed = CountDownLatch(1)
            session.close { closed.countDown() }
            closed.await(3, TimeUnit.SECONDS)
            nativeHost.shutdownOverlayWarmup()
            javax.swing.SwingUtilities.invokeAndWait { frame.dispose() }
            x11.XCloseDisplay(display)
        }
    }

    @Test
    fun `libmpv initializes headless instance and reports version`() {
        val requireMpv = System.getenv("CI")?.equals("true", ignoreCase = true) == true ||
            System.getProperty("cloudstream.requireMpv")?.equals("true", ignoreCase = true) == true

        if (!MpvLibrary.isAvailable) {
            if (requireMpv) {
                fail<Unit>("libmpv-2.dll must be available when CI=true or -Dcloudstream.requireMpv=true")
            } else {
                Assumptions.assumeTrue(false, "libmpv-2.dll not present locally; pass -Dcloudstream.requireMpv=true to require")
            }
        }

        DesktopPlayerNativeHost.current.initPlatformEarly()
        DesktopPlayerNativeHost.current.onBeforeMpvInit()
        val lib = MpvLibrary.INSTANCE
        val handle = lib.mpv_create()
        assertNotNull(handle, "mpv_create() must return a non-null native handle")
        try {
            assertEquals(0, lib.mpv_set_option_string(handle!!, "vo", "null"), "Setting null video output must succeed")
            assertEquals(0, lib.mpv_set_option_string(handle, "ao", "null"), "Setting null audio output must succeed")
            assertEquals(0, lib.mpv_set_option_string(handle, "config", "no"), "Disabling user mpv.conf must succeed")
            assertEquals(0, lib.mpv_initialize(handle), "mpv_initialize() must return 0 for headless instance")

            val mpvVersion = MpvLibrary.getPropertyString(handle, "mpv-version")
            assertFalse(mpvVersion.isNullOrBlank(), "Native libmpv must expose non-blank mpv-version property")
        } finally {
            if (handle != null) {
                lib.mpv_terminate_destroy(handle)
            }
        }
    }
}
