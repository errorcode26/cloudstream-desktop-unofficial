package com.lagradost.cloudstream3.desktop.platform.browser

import com.lagradost.cloudstream3.desktop.network.webview.BrowserFetchResult
import com.lagradost.cloudstream3.desktop.platform.PlatformBackendRegistry
import com.lagradost.cloudstream3.desktop.platform.sandbox.ProcessMemorySnapshot
import com.lagradost.common.platform.PlatformPaths
import okhttp3.Cookie
import okhttp3.HttpUrl
import java.awt.Canvas
import java.io.Closeable

enum class WebView2Profile(val label: String) {
    PLAYER("Player controls / trailer"),
    BROWSER("Browser tasks"),
    UNKNOWN("Unknown profile"),
}

data class WebView2ProfileSample(
    val profile: WebView2Profile,
    val processCount: Int,
    val memorySampleCount: Int,
    val memory: ProcessMemorySnapshot?,
    val cpuPercentOfOneCore: Double?,
)

data class WebView2ProcessReport(val profiles: List<WebView2ProfileSample>)

interface EmbeddedBrowserSession : Closeable {
    val isClosed: Boolean
    val currentUrl: String?
    fun createCanvas(): Canvas
    fun navigate(url: String, headers: Map<String, String> = emptyMap())
    fun reload()
    suspend fun evaluateJs(expression: String, timeoutMs: Long = 30_000L): String?
    suspend fun awaitOriginAndFetch(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        timeoutMs: Long = 10_000L,
    ): BrowserFetchResult?
}

interface EmbeddedBrowserBackend {
    val isSupported: Boolean get() = true
    val isAvailable: Boolean
    val userAgent: String?
    fun createSession(width: Int = 1280, height: Int = 720): EmbeddedBrowserSession
    fun clearBrowserCookies(domain: String? = null)
    suspend fun clearanceCookiesForUrl(url: HttpUrl): List<Cookie>
    suspend fun captureProcessReport(owner: ProcessHandle): WebView2ProcessReport?
}

interface SecureCookieVaultBackend {
    fun initialize(): List<Cookie>
    fun saveCookies(cookies: Collection<Cookie>)
    fun getClearanceCookie(host: String): Cookie?
    fun getAllUnexpired(): List<Cookie>
    fun getCookieMapForHost(host: String): Map<String, String>
    fun removeForHost(host: String)
    fun clearAll()
}

internal object UnsupportedEmbeddedBrowserBackend : EmbeddedBrowserBackend {
    override val isSupported: Boolean = false
    override val isAvailable: Boolean = false
    override val userAgent: String? = null

    override fun createSession(width: Int, height: Int): EmbeddedBrowserSession {
        throw UnsupportedOperationException(
            "Embedded WebView challenge backend is not implemented for ${PlatformPaths.currentOS}",
        )
    }

    override fun clearBrowserCookies(domain: String?) = Unit

    override suspend fun clearanceCookiesForUrl(url: HttpUrl): List<Cookie> = emptyList()

    override suspend fun captureProcessReport(owner: ProcessHandle): WebView2ProcessReport? = null
}

internal object PosixCookieVaultBackend : SecureCookieVaultBackend by FileCookieVault(PosixOwnerOnlyCookieProtector)

object DesktopBrowserBackends {
    @Volatile
    var browser: EmbeddedBrowserBackend =
        PlatformBackendRegistry.activeProvider?.createBrowserBackend() ?: UnsupportedEmbeddedBrowserBackend

    @Volatile
    var cookieVault: SecureCookieVaultBackend =
        PlatformBackendRegistry.activeProvider?.createCookieVault() ?: PosixCookieVaultBackend

    val cookieProtector: CookieByteProtector
        get() = PlatformBackendRegistry.activeProvider?.createCookieProtector() ?: PosixOwnerOnlyCookieProtector
}
