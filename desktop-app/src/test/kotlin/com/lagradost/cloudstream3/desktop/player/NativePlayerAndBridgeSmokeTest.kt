package com.lagradost.cloudstream3.desktop.player

import com.lagradost.cloudstream3.desktop.player.webview.NativePlayerBridge
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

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
