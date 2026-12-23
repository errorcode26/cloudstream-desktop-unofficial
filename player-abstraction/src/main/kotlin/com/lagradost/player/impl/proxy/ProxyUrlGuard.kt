package com.lagradost.player.impl.proxy

import java.net.InetAddress
import java.net.URI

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
            val addresses = InetAddress.getAllByName(host)
            addresses.isEmpty() || addresses.any { isPrivateAddress(it) }
        } catch (_: Throwable) {
            true
        }
    }

    private fun isPrivateAddress(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress ||
            addr.isAnyLocalAddress || addr.isMulticastAddress
        ) {
            return true
        }
        val bytes = addr.address
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 100 && b1 in 64..127) return true // Carrier-grade NAT 100.64.0.0/10
        }
        if (bytes.size == 16) {
            if ((bytes[0].toInt() and 0xFE) == 0xFC) return true // IPv6 unique local fc00::/7
            // IPv4-mapped IPv6 addresses (::ffff:a.b.c.d)
            val isMapped = (0..9).all { bytes[it].toInt() == 0 } && bytes[10].toInt() == 0xFF && bytes[11].toInt() == 0xFF
            if (isMapped) {
                val v4 = byteArrayOf(bytes[12], bytes[13], bytes[14], bytes[15])
                val mapped = try {
                    InetAddress.getByAddress(v4)
                } catch (_: Throwable) {
                    return true
                }
                return isPrivateAddress(mapped)
            }
        }
        return false
    }
}
