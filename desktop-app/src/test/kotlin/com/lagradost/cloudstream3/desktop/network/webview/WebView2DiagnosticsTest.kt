package com.lagradost.cloudstream3.desktop.network.webview

import com.lagradost.cloudstream3.desktop.os.windows.webview.WebView2ProcessDiagnostics
import com.lagradost.cloudstream3.desktop.os.windows.webview.WebView2ProcessInfo
import com.lagradost.cloudstream3.desktop.platform.browser.WebView2Profile
import com.lagradost.cloudstream3.desktop.player.webview.PlayerWebViewTimings
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WebView2DiagnosticsTest {
    @Test
    fun `identifies player and browser profiles and assigns helpers to their parent`() {
        val profiles = WebView2ProcessDiagnostics.profilesFor(
            listOf(
                WebView2ProcessInfo(10, 1, """msedgewebview2.exe "--user-data-dir=C:\Profile With Space\CloudStreamWebView2" """),
                WebView2ProcessInfo(11, 10, "msedgewebview2.exe --type=renderer"),
                WebView2ProcessInfo(12, 11, null),
                WebView2ProcessInfo(20, 1, """msedgewebview2.exe --user-data-dir="C:\App Data\CloudStreamDesktop\webview2_runtime" """),
                WebView2ProcessInfo(21, 20, "msedgewebview2.exe --type=gpu-process"),
                WebView2ProcessInfo(30, 1, "msedgewebview2.exe --other=C:/CloudStreamWebView2"),
            ),
        )

        assertEquals(
            mapOf(
                10L to WebView2Profile.PLAYER,
                11L to WebView2Profile.PLAYER,
                12L to WebView2Profile.PLAYER,
                20L to WebView2Profile.BROWSER,
                21L to WebView2Profile.BROWSER,
                30L to WebView2Profile.UNKNOWN,
            ),
            profiles,
        )
    }

    @Test
    fun `records first ready notification and native close duration for each player session`() {
        var clock = 0L
        val session = PlayerWebViewTimings.Session { clock * 1_000_000 }
        session.begin()
        assertNull(PlayerWebViewTimings.capture()?.readyAfterMillis)

        clock = 40
        session.ready()
        clock = 75
        session.ready()
        assertEquals(40L, PlayerWebViewTimings.capture()?.readyAfterMillis)

        session.startClosing()
        clock = 100
        assertEquals(25L, PlayerWebViewTimings.capture()?.closeInProgressMillis)
        session.finishClosing()
        clock = 120
        assertEquals(25L, PlayerWebViewTimings.capture()?.closeCallMillis)
        assertNull(PlayerWebViewTimings.capture()?.closeInProgressMillis)

        session.begin()
        assertNull(PlayerWebViewTimings.capture()?.readyAfterMillis)
        assertNull(PlayerWebViewTimings.capture()?.closeCallMillis)
    }
}
