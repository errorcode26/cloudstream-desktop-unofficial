package com.lagradost.cloudstream3.desktop.os.windows.webview

import com.lagradost.cloudstream3.desktop.platform.browser.CookieByteProtector
import com.lagradost.cloudstream3.desktop.platform.browser.EmbeddedBrowserBackend
import com.lagradost.cloudstream3.desktop.platform.browser.EmbeddedBrowserSession
import com.lagradost.cloudstream3.desktop.platform.browser.FileCookieVault
import com.lagradost.cloudstream3.desktop.platform.browser.SecureCookieVaultBackend
import com.lagradost.cloudstream3.desktop.platform.browser.WebView2ProcessReport
import com.sun.jna.platform.win32.Crypt32Util
import okhttp3.Cookie
import okhttp3.HttpUrl

internal object WindowsDpapiCookieProtector : CookieByteProtector {
    override fun protect(plainBytes: ByteArray): ByteArray = Crypt32Util.cryptProtectData(plainBytes)
    override fun unprotect(storedBytes: ByteArray): ByteArray = Crypt32Util.cryptUnprotectData(storedBytes)
}

internal object WindowsBrowserBackend : EmbeddedBrowserBackend {
    override val isAvailable: Boolean get() = WindowsWebView2Runtime.isAvailable
    override val userAgent: String? get() = WindowsWebView2Runtime.userAgent

    override fun createSession(width: Int, height: Int): EmbeddedBrowserSession =
        WindowsWebView2Session(width, height)

    override fun clearBrowserCookies(domain: String?) {
        WindowsWebView2Runtime.clearBrowserCookies(domain)
    }

    override suspend fun clearanceCookiesForUrl(url: HttpUrl): List<Cookie> =
        WindowsWebView2Runtime.clearanceCookiesForUrl(url)

    override suspend fun captureProcessReport(owner: ProcessHandle): WebView2ProcessReport? =
        WebView2ProcessDiagnostics.capture(owner)
}

internal object WindowsDpapiVaultAdapter : SecureCookieVaultBackend by FileCookieVault(WindowsDpapiCookieProtector)
