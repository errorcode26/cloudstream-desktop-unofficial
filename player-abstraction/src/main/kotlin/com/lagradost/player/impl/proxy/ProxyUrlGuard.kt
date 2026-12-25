package com.lagradost.player.impl.proxy

import com.lagradost.common.net.PrivateAddresses
import okhttp3.Dns
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException

/**
 * Blocks proxy fetches that target loopback, private LAN, link-local, or otherwise non-public
 * addresses. Shared by local-only endpoints such as the image proxy to prevent SSRF.
 */
internal object ProxyUrlGuard {
    fun isBlockedOrPrivateUrl(rawUrl: String): Boolean {
        val lower = rawUrl.lowercase().trim()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return true

        val uri = try {
            URI(rawUrl)
        } catch (_: Throwable) {
            return true
        }
        val host = uri.host?.lowercase()?.trim()?.trimEnd('.')?.trim('[', ']') ?: return true
        if (host.isBlank()) return true
        if (host == "localhost" || host == "0.0.0.0" || host == "::1" || host == "127.0.0.1") return true
        if (host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".lan") ||
            host.endsWith(".home") || host.endsWith(".arpa")
        ) {
            return true
        }

        return try {
            resolvePublicAddresses(host).isNotEmpty()
        } catch (_: Throwable) {
            true
        }
    }

    // Used as the OkHttp Dns resolver, so the checked addresses are the exact ones the client connects to.
    fun resolvePublicAddresses(hostname: String): List<InetAddress> {
        val addresses = Dns.SYSTEM.lookup(hostname)
        if (addresses.isEmpty() || addresses.any { PrivateAddresses.isPrivateOrReserved(it) }) {
            throw UnknownHostException("Blocked private address for $hostname")
        }
        return addresses
    }
}
