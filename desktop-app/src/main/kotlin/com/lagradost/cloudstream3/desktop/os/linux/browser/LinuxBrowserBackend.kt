package com.lagradost.cloudstream3.desktop.os.linux.browser

import com.lagradost.cloudstream3.desktop.platform.browser.EmbeddedBrowserBackend
import com.lagradost.cloudstream3.desktop.platform.browser.EmbeddedBrowserSession
import com.lagradost.cloudstream3.desktop.platform.browser.WebView2ProcessReport
import okhttp3.Cookie
import okhttp3.HttpUrl

internal object LinuxBrowserBackend : EmbeddedBrowserBackend {
    override val isSupported: Boolean = false
    override val isAvailable: Boolean = false
    override val userAgent: String? = null

    override fun createSession(width: Int, height: Int): EmbeddedBrowserSession {
        throw UnsupportedOperationException("Embedded WebView backend is not implemented on Linux.")
    }

    override fun clearBrowserCookies(domain: String?) = Unit

    override suspend fun clearanceCookiesForUrl(url: HttpUrl): List<Cookie> = emptyList()

    override suspend fun captureProcessReport(owner: ProcessHandle): WebView2ProcessReport? = null
}
