package com.lagradost.cloudstream3.desktop.sandbox.host

import com.lagradost.cloudstream3.desktop.platform.browser.DesktopBrowserBackends
import com.lagradost.cloudstream3.desktop.sandbox.protocol.SerializableCookie
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerCallbackResponse
import com.lagradost.cloudstream3.network.CloudflareKiller
import kotlinx.coroutines.runInterruptible
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun verificationTarget(url: String?, claimedHost: String?): HttpUrl? {
    val target = url?.toHttpUrlOrNull() ?: return null
    return target.takeIf {
        it.host.equals(claimedHost, ignoreCase = true) && it.username.isEmpty() && it.password.isEmpty()
    }
}

internal suspend fun solveForWorker(
    callbackId: Long,
    target: HttpUrl,
    headers: Map<String, String>,
    verify: (String, String, Map<String, String>) -> Boolean = CloudflareKiller.Companion::solveWithEmbeddedWebView,
    cookiesForUrl: suspend (HttpUrl) -> List<Cookie> = { url -> DesktopBrowserBackends.browser.clearanceCookiesForUrl(url) },
    userAgent: () -> String? = { DesktopBrowserBackends.browser.userAgent },
): WorkerCallbackResponse {
    if (!runInterruptible { verify(target.toString(), target.host, headers) }) {
        return WorkerCallbackResponse(callbackId, success = false, error = "Verification failed.")
    }
    val now = System.currentTimeMillis()
    val clearance = cookiesForUrl(target)
        .filter { it.name == "cf_clearance" && it.expiresAt > now && it.matches(target) && it.value.isNotEmpty() }
        .map { cookie ->
            SerializableCookie(
                name = cookie.name,
                value = cookie.value,
                domain = cookie.domain,
                path = cookie.path,
                expiresAt = cookie.expiresAt.takeIf { cookie.persistent },
                secure = cookie.secure,
                httpOnly = cookie.httpOnly,
                hostOnly = cookie.hostOnly,
            )
        }
    if (clearance.isEmpty()) {
        return WorkerCallbackResponse(callbackId, success = false, error = "No clearance cookie for the requested URL.")
    }
    return WorkerCallbackResponse(callbackId, success = true, cookies = clearance, userAgent = userAgent())
}
