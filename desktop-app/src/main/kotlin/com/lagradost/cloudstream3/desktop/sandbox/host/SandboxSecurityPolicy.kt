package com.lagradost.cloudstream3.desktop.sandbox.host

import com.lagradost.cloudstream3.desktop.core.preference.PreferenceKeys
import com.lagradost.common.storage.DesktopDataStore
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.net.InetAddress

object SandboxSecurityPolicy {

    val PROTECTED_HOST_KEYS = setOf(
        "trusted_plugins",
        DesktopDataStore.TRUSTED_PLUGINS_KEY,
        DesktopDataStore.PREF_ALLOW_CF_BYPASS,
        PreferenceKeys.USER_PROVIDER_API,
        "low_memory_extensions",
        "user_custom_sites",
        "preferred_player",
        "home_active_providers",
        "preferred_provider_name",
        "last_active_plugin_jar",
        "last_plugin_sync_timestamp",
        "search_history",
        "search_preference_providers",
        "pref_allow_cf_bypass",
        "dns_provider",
        "dns_over_https",
        "pref_dns_mode",
        "user_agent",
        "player_subsource_api_key",
        "subdl_api_key",
    )

    val PROTECTED_HOST_PREFIXES = setOf(
        "tracker_",
        "player_subsource_",
        "oauth_",
        "discord_",
    )

    fun isProtectedHostKey(key: String): Boolean {
        val lower = key.lowercase()
        return PROTECTED_HOST_KEYS.any { it.equals(lower, ignoreCase = true) } ||
            PROTECTED_HOST_PREFIXES.any { lower.startsWith(it) }
    }

    fun sandboxSettingFilter(): (String) -> Boolean {
        val allowedExactKeys = setOf(
            DesktopDataStore.PREF_ALLOW_CF_BYPASS,
            com.lagradost.cloudstream3.network.CloudflareKiller.PREF_TLS_BOUND_HOSTS,
            PreferenceKeys.USER_PROVIDER_API,
            "user_custom_sites",
            DesktopDataStore.TRUSTED_PLUGINS_KEY,
            "dns_provider",
            "dns_over_https",
            "pref_dns_mode",
            "user_agent"
        )
        val schemaStorageKeys = com.lagradost.common.storage.PluginSettingsSchemaRegistry.schemas.values
            .flatMap { it.values }.map { it.storageKey }.toSet()
        val schemaPrefixes = com.lagradost.common.storage.PluginSettingsSchemaRegistry.schemas.keys

        return { key ->
            allowedExactKeys.contains(key) ||
                schemaStorageKeys.contains(key) ||
                schemaPrefixes.any { prefix -> key.startsWith(prefix) } ||
                key.startsWith("cf_silenced_") ||
                key.startsWith("pref_plugin_")
        }
    }

    fun filterSandboxSettings(settings: Map<String, String>): Map<String, String> {
        val allowed = sandboxSettingFilter()
        return settings.filterKeys(allowed)
    }

    fun filterSandboxKeys(keys: Collection<String>): List<String> {
        val allowed = sandboxSettingFilter()
        return keys.filter(allowed)
    }

    fun isBlockedOrPrivateUrl(rawUrl: String): Boolean {
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return true
        val scheme = parsed.scheme.lowercase()
        if (scheme != "http" && scheme != "https") return true

        val host = parsed.host.lowercase().trim()
        if (host.isEmpty() || host == "localhost" || host == "0.0.0.0" || host == "::1" || host == "127.0.0.1") return true
        if (host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".lan") || host.endsWith(".home") || host.endsWith(".arpa")) return true

        return try {
            val addresses = InetAddress.getAllByName(host)
            addresses.any { addr ->
                addr.isLoopbackAddress ||
                    addr.isSiteLocalAddress ||
                    addr.isLinkLocalAddress ||
                    addr.isAnyLocalAddress ||
                    addr.isMulticastAddress ||
                    isBlockedSpecialRange(addr)
            }
        } catch (_: Throwable) {
            true
        }
    }

    fun isBlockedSpecialRange(addr: InetAddress): Boolean {
        val bytes = addr.address
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            return b0 == 0 ||
                (b0 == 100 && b1 in 64..127) || // CGNAT
                (b0 == 198 && (b1 == 18 || b1 == 19)) || // Benchmarking 198.18.0.0/15
                b0 >= 224 // Multicast + reserved/broadcast
        }
        if (bytes.size == 16) {
            if ((bytes[0].toInt() and 0xFE) == 0xFC) return true // fc00::/7 ULA
            // IPv4-compatible ::a.b.c.d
            val first12Zero = (0 until 12).all { bytes[it].toInt() == 0 }
            if (first12Zero) return true
            // NAT64 64:ff9b::/96
            if ((bytes[0].toInt() and 0xFF) == 0x00 && (bytes[1].toInt() and 0xFF) == 0x64 &&
                (bytes[2].toInt() and 0xFF) == 0xFF && (bytes[3].toInt() and 0xFF) == 0x9B
            ) {
                return true
            }
            // 6to4 2002::/16
            if ((bytes[0].toInt() and 0xFF) == 0x20 && (bytes[1].toInt() and 0xFF) == 0x02) return true
        }
        return false
    }

    fun isCarrierGradeNat(addr: InetAddress): Boolean {
        val bytes = addr.address
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 100 && (b1 in 64..127)) return true
        }
        return false
    }

    fun isIpv6UniqueLocal(addr: InetAddress): Boolean {
        val bytes = addr.address
        return bytes.size == 16 && (bytes[0].toInt() and 0xFE) == 0xFC
    }

    fun pruneWorkerClasspath(rawClasspath: String): String {
        if (rawClasspath.isBlank()) return ""
        val entries = rawClasspath.split(File.pathSeparator).filter { it.isNotBlank() }
        val pruned = entries.filter { entry ->
            val lower = entry.lowercase()
            val name = File(entry).name.lowercase()
            val isUiDependency = name.contains("skiko") ||
                name.contains("compose") ||
                name.contains("haze") ||
                name.contains("coil") ||
                name.contains("decompose") ||
                name.contains("essenty") ||
                name.contains("sqldelight") ||
                name.contains("kdiscordipc") ||
                name.contains("webview2") ||
                name.startsWith("runtime-desktop") ||
                name.startsWith("ui-desktop") ||
                name.startsWith("ui-graphics-desktop") ||
                name.startsWith("ui-text-desktop") ||
                name.startsWith("ui-unit-desktop") ||
                name.startsWith("foundation-desktop") ||
                name.startsWith("material-desktop") ||
                name.startsWith("material3-desktop") ||
                name.startsWith("material-ripple-desktop") ||
                name.startsWith("material-icons-") ||
                lower.contains("org.jetbrains.compose") ||
                lower.contains("androidx.compose") ||
                lower.contains("org.jetbrains.skiko") ||
                lower.contains("dev.chrisbanes.haze") ||
                lower.contains("io.coil-kt") ||
                lower.contains("com.arkivanov.decompose") ||
                lower.contains("com.arkivanov.essenty") ||
                lower.contains("app.cash.sqldelight")
            !isUiDependency
        }
        return pruned.joinToString(File.pathSeparator)
    }
}
