package eu.kanade.tachiyomi.network

import android.content.Context
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import eu.kanade.tachiyomi.network.interceptor.UncaughtExceptionInterceptor
import eu.kanade.tachiyomi.network.interceptor.UserAgentInterceptor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Cache
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.File
import java.net.CookieHandler
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class NetworkHelper(
    private val context: Context,
) {
    val cookieStore = PersistentCookieStore(context)

    init {
        CookieHandler.setDefault(
            CookieManager(cookieStore, CookiePolicy.ACCEPT_ALL),
        )
    }

    private val userAgent =
        MutableStateFlow(
            "Mozilla/5.0 (Linux; Android 10; K) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
        )
    val userAgentFlow = userAgent.asStateFlow()

    @Volatile
    var onUserAgentUpdated: (() -> Unit)? = null

    fun defaultUserAgentProvider(): String = userAgent.value

    fun updateUserAgent(newUserAgent: String) {
        if (newUserAgent.isNotBlank() && userAgent.value != newUserAgent) {
            userAgent.value = newUserAgent
            System.setProperty("http.agent", newUserAgent)
            onUserAgentUpdated?.invoke()
        }
    }

    private val cacheDir: File
        get() = File(context.cacheDir, "mihon_network_cache").apply { mkdirs() }

    private val ipv4PreferredDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            return all.filterIsInstance<Inet4Address>().ifEmpty { all }
        }
    }

    private val baseClientBuilder: OkHttpClient.Builder
        get() =
            OkHttpClient
                .Builder()
                // Avoid concurrent Happy Eyeballs socket connect/close races that trigger EXCEPTION_INVALID_HANDLE in Windows AppContainer.
                .fastFallback(false)
                .dns(ipv4PreferredDns)
                .cookieJar(PersistentCookieJar(cookieStore))
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .callTimeout(2, TimeUnit.MINUTES)
                .cache(
                    Cache(
                        directory = cacheDir,
                        maxSize = 10L * 1024L * 1024L,
                    ),
                ).addInterceptor(UncaughtExceptionInterceptor())
                .addInterceptor(UserAgentInterceptor(::defaultUserAgentProvider))
                .addInterceptor(
                    CloudflareInterceptor(
                        cookieStore = cookieStore,
                        setUserAgent = ::updateUserAgent,
                    ),
                )

    val client: OkHttpClient by lazy { baseClientBuilder.build() }

    @Deprecated("The regular client handles Cloudflare by default")
    @Suppress("UNUSED")
    val cloudflareClient: OkHttpClient by lazy { client }

    fun shutdown() {
        runCatching { client.dispatcher.executorService.shutdown() }
        runCatching { client.connectionPool.evictAll() }
        runCatching { client.cache?.close() }
    }
}
