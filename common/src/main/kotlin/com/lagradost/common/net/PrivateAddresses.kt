package com.lagradost.common.net

import java.net.InetAddress

/**
 * True for loopback, private, link-local, multicast and other non-public address ranges.
 * Shared by the proxy SSRF guards, sandbox fetch guard and AIA certificate downloads.
 */
object PrivateAddresses {
    fun isPrivateOrReserved(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress ||
            addr.isAnyLocalAddress || addr.isMulticastAddress
        ) {
            return true
        }
        val bytes = addr.address
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0) return true // 0.0.0.0/8
            if (b0 == 100 && b1 in 64..127) return true // Carrier-grade NAT 100.64.0.0/10
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return true // Benchmarking 198.18.0.0/15
            if (b0 >= 240) return true // Reserved 240.0.0.0/4
            return false
        }
        if (bytes.size == 16) {
            if ((bytes[0].toInt() and 0xFE) == 0xFC) return true // fc00::/7
            if ((0 until 12).all { bytes[it].toInt() == 0 }) return true // IPv4-compatible ::a.b.c.d
            if ((bytes[0].toInt() and 0xFF) == 0x00 && (bytes[1].toInt() and 0xFF) == 0x64 &&
                (bytes[2].toInt() and 0xFF) == 0xFF && (bytes[3].toInt() and 0xFF) == 0x9B
            ) {
                return true // NAT64 64:ff9b::/96
            }
            if ((bytes[0].toInt() and 0xFF) == 0x20 && (bytes[1].toInt() and 0xFF) == 0x02) {
                return true // 6to4 2002::/16
            }
            // IPv4-mapped IPv6 addresses (::ffff:a.b.c.d)
            val isMapped = (0..9).all { bytes[it].toInt() == 0 } && bytes[10].toInt() == 0xFF && bytes[11].toInt() == 0xFF
            if (isMapped) {
                val mapped = runCatching {
                    InetAddress.getByAddress(byteArrayOf(bytes[12], bytes[13], bytes[14], bytes[15]))
                }.getOrNull()
                return mapped == null || isPrivateOrReserved(mapped)
            }
        }
        return false
    }
}
