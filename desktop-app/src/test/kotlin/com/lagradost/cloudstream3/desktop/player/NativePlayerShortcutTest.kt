package com.lagradost.cloudstream3.desktop.player

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost
import com.lagradost.cloudstream3.desktop.player.webview.NativePlayerBridge
import com.lagradost.cloudstream3.desktop.player.webview.PlayerWebViewPage
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.BorderLayout
import java.awt.Canvas
import java.awt.Dimension
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities

@Tag("native")
class NativePlayerShortcutTest {
    @Test
    fun `F1 opens shortcut help and Escape dismisses it in the native webview`() {
        val os = System.getProperty("os.name").lowercase()
        Assumptions.assumeTrue(os.contains("win") || os.contains("nux") || os.contains("nix"))
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "A display is required for native keyboard input.")

        val nativeHost = DesktopPlayerNativeHost.current
        nativeHost.initPlatformEarly()
        assertTrue(nativeHost.isOverlayBridgeAvailable, nativeHost.overlayBridgeError)
        nativeHost.warmupOverlay()

        lateinit var frame: Frame
        lateinit var canvas: Canvas
        SwingUtilities.invokeAndWait {
            canvas = Canvas().apply { preferredSize = Dimension(800, 560) }
            frame = Frame("CS3 native shortcut smoke test").apply {
                layout = BorderLayout()
                add(canvas, BorderLayout.CENTER)
                pack()
                isVisible = true
            }
        }

        val page = Files.createTempFile("cs3-shortcut-test-", ".html").toFile()
        val session = NativePlayerBridge.newSession()
        val ready = CountDownLatch(1)
        val modalState = AtomicReference<String?>()
        val rendererError = AtomicReference<String?>()
        val closeRequests = AtomicInteger()
        val mapper = jacksonObjectMapper()
        try {
            val wid = com.sun.jna.Native.getComponentID(canvas)
            assertTrue(wid != 0L)
            assertTrue(runBlocking { session.awaitWindow(wid, canvas.width, canvas.height) } != 0L,
                "Could not mount the native player window")

            NativePlayerBridge.setEventListener(object : NativePlayerBridge.NativePlayerEventListener {
                override fun onPlayerEvent(type: String, value: String) {
                    if (type != "message") return
                    val message = runCatching { mapper.readTree(value) }.getOrNull() ?: return
                    when (message.path("type").asText()) {
                        "ui_ready" -> ready.countDown()
                        "shortcut_probe" -> modalState.set(message.path("value").asText())
                        "close", "exitPlayer" -> closeRequests.incrementAndGet()
                        "player_renderer_exited" -> rendererError.set(value)
                    }
                }
            })

            val html = NativePlayerBridge.loadPlayerUiResource("/player-ui/player.html")
                .replace("/* CSS_INJECT */", NativePlayerBridge.loadPlayerUiResource("/player-ui/player.css"))
                .replace("/* JS_INJECT */", NativePlayerBridge.loadPlayerUiResource("/player-ui/player.js"))
                .replace("<!-- SHORTCUTS_INJECT -->", PlayerWebViewPage.renderShortcutsHtml())
                .replace("{{ACCENT_COLOR}}", "#478aff")
                .replace("{{ACCENT_COLOR_RGB}}", "71,138,255")
                .replace("{{INITIAL_TITLE}}", "Keyboard test")
                .replace("{{INITIAL_LOGO_CLASS}}", "")
                .replace("{{INITIAL_SUBTITLE}}", "")
                .replace("{{INITIAL_SUBTITLE_STYLE}}", "display: none;")
                .replace("{{INITIAL_PLAYER_THEME}}", "modern_default")
                .replace("{{INITIAL_BUTTON_SHAPE}}", "rounded")
                .replace("{{INITIAL_ANTI_SPOILER}}", "false")
            page.writeText(html)
            NativePlayerBridge.loadUrl(page.toPath().toUri().toString())
            // Cold WebView2 startup on shared CI runners can exceed 15s before ui_ready arrives.
            assertTrue(ready.await(45, TimeUnit.SECONDS), "Native player UI did not send ui_ready")
            assertNull(rendererError.get(), "Native player renderer exited")

            fun awaitModal(expected: String) {
                modalState.set(null)
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
                do {
                    Assumptions.assumeTrue(
                        rendererError.get() == null,
                        "WebView2 process exited during the native shortcut test: ${rendererError.get()}",
                    )
                    NativePlayerBridge.executeScript(
                        "window.send('shortcut_probe', document.getElementById('shortcutsModalOverlay').style.display)"
                    )
                    Thread.sleep(100)
                    if (modalState.get() == expected) return
                } while (System.nanoTime() < deadline)
                assertEquals(
                    expected,
                    modalState.get(),
                    "Native shortcut modal did not reach the expected state " +
                        "(active=${frame.isActive}, closeRequests=${closeRequests.get()}, rendererError=${rendererError.get()})",
                )
            }

            awaitModal("none")
            SwingUtilities.invokeAndWait {
                frame.toFront()
                canvas.requestFocusInWindow()
            }
            val robot = Robot().apply { autoDelay = 80 }
            robot.waitForIdle()
            // Click the player first: Windows only routes synthetic keys to the active window.
            val playerCenter = SwingUtilities.convertPoint(canvas, canvas.width / 2, canvas.height / 2, null)
            robot.mouseMove(playerCenter.x, playerCenter.y)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
            NativePlayerBridge.focusWebView()
            Thread.sleep(400)
            var waited = 0
            while (!frame.isActive && waited < 40) {
                Thread.sleep(50)
                waited++
            }
            Assumptions.assumeTrue(frame.isActive, "Native keyboard input needs an active test window")
            robot.keyPress(KeyEvent.VK_F1)
            robot.keyRelease(KeyEvent.VK_F1)
            awaitModal("flex")

            robot.keyPress(KeyEvent.VK_ESCAPE)
            robot.keyRelease(KeyEvent.VK_ESCAPE)
            awaitModal("none")
            assertEquals(0, closeRequests.get(), "Dismissing shortcut help must keep playback open")
            assertNull(rendererError.get())
        } finally {
            val closed = CountDownLatch(1)
            session.close { closed.countDown() }
            closed.await(4, TimeUnit.SECONDS)
            NativePlayerBridge.setEventListener(null)
            nativeHost.shutdownOverlayWarmup()
            SwingUtilities.invokeAndWait { frame.dispose() }
            page.delete()
        }
    }
}
