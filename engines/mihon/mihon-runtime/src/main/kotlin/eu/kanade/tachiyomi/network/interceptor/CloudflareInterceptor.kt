package eu.kanade.tachiyomi.network.interceptor

import com.lagradost.mihon.ipc.MihonCookieDto
import eu.kanade.tachiyomi.network.PersistentCookieStore
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

data class ChallengeSolveResult(
    val cookies: List<MihonCookieDto> = emptyList(),
    val userAgent: String? = null,
)

fun interface CloudflareSolverBridge {
    fun solve(
        url: String,
        host: String,
        headers: Map<String, String>,
    ): ChallengeSolveResult?
}

class CloudflareInterceptor(
    private val cookieStore: PersistentCookieStore,
    private val setUserAgent: (String) -> Unit,
) : Interceptor {
    companion object {
        private val ERROR_CODES = listOf(403, 503)
        private val SERVER_CHECK = setOf("cloudflare-nginx", "cloudflare")

        @Volatile
        var solverBridge: CloudflareSolverBridge? = null
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        val originalResponse = chain.proceed(originalRequest)

        val serverHeader = originalResponse.header("Server")?.lowercase()
        if (!(originalResponse.code in ERROR_CODES && serverHeader in SERVER_CHECK)) {
            return originalResponse
        }

        val bridge = solverBridge
            ?: throw IOException("Protection challenge (${originalResponse.code}) on ${originalRequest.url.host} requires host solver")

        originalResponse.close()

        val headerMap = buildMap<String, String> {
            for (i in 0 until originalRequest.headers.size) {
                put(originalRequest.headers.name(i), originalRequest.headers.value(i))
            }
        }
        val result = bridge.solve(
            url = originalRequest.url.toString(),
            host = originalRequest.url.host,
            headers = headerMap,
        ) ?: throw IOException("Protection challenge solver returned no clearance for ${originalRequest.url.host}")

        if (!result.userAgent.isNullOrBlank()) {
            setUserAgent(result.userAgent)
        }

        if (result.cookies.isNotEmpty()) {
            val okCookies = result.cookies.mapNotNull { dto ->
                runCatching {
                    val builder = Cookie.Builder()
                        .name(dto.name)
                        .value(dto.value)
                        .path(dto.path.ifBlank { "/" })
                    if (dto.hostOnly) {
                        builder.hostOnlyDomain(dto.domain.removePrefix("."))
                    } else {
                        builder.domain(dto.domain.removePrefix("."))
                    }
                    dto.expiresAt?.let { builder.expiresAt(it) }
                    if (dto.secure) builder.secure()
                    if (dto.httpOnly) builder.httpOnly()
                    builder.build()
                }.getOrNull()
            }
            if (okCookies.isNotEmpty()) {
                cookieStore.addAll(originalRequest.url, okCookies)
            }
        }

        val retryRequest = buildRequestWithStoredCookies(originalRequest, originalRequest.url, result.userAgent)
        return chain.proceed(retryRequest)
    }

    private fun buildRequestWithStoredCookies(
        originalRequest: Request,
        url: HttpUrl,
        userAgent: String?,
    ): Request {
        val builder = originalRequest.newBuilder()
        if (!userAgent.isNullOrBlank()) {
            builder.header("User-Agent", userAgent)
        }
        val storedCookies = cookieStore.get(url)
        if (storedCookies.isNotEmpty()) {
            val cookieHeader = storedCookies.joinToString("; ") { "${it.name}=${it.value}" }
            builder.header("Cookie", cookieHeader)
        }
        return builder.build()
    }
}
