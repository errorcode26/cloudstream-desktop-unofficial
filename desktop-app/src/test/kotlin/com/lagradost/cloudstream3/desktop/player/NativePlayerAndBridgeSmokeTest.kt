package com.lagradost.cloudstream3.desktop.player

import com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost
import com.lagradost.cloudstream3.desktop.player.webview.NativePlayerBridge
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

            NativePlayerBridge.setEventListener(object : NativePlayerBridge.NativePlayerEventListener {
                override fun onPlayerEvent(type: String, value: String) {
                    if (type == "message") {
                        if (value.contains("\"ui_ready\"") || value.contains("\"presentation_ready\"")) {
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
            NativePlayerBridge.loadUrl("data:text/html;charset=utf-8,<html><body style='background:transparent'></body></html>")
            NativePlayerBridge.executeScript("window.chrome && window.chrome.webview && window.chrome.webview.postMessage(JSON.stringify({type:'ui_ready'}));")
            assertTrue(readyLatch.await(5, TimeUnit.SECONDS), "Timed out waiting for WebKitGTK shim ui_ready message")
            assertNull(rendererFailure.get(), "WebKitGTK renderer failed unexpectedly: ${rendererFailure.get()}")
        } finally {
            if (videoXid != 0L) {
                val closeLatch = CountDownLatch(1)
                session.close { closeLatch.countDown() }
                closeLatch.await(3, TimeUnit.SECONDS)
            } else {
                session.close()
            }
            NativePlayerBridge.setEventListener(null)
            javax.swing.SwingUtilities.invokeAndWait { frame.dispose() }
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
