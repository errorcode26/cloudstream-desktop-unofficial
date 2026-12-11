package com.lagradost.cloudstream3.desktop.platform.browser

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.lagradost.cloudstream3.desktop.network.DesktopCookieJar
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import okhttp3.Cookie
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal interface CookieByteProtector {
    fun protect(plainBytes: ByteArray): ByteArray
    fun unprotect(storedBytes: ByteArray): ByteArray
    fun applyFilePermissions(file: File) = Unit
}

internal object PosixOwnerOnlyCookieProtector : CookieByteProtector {
    private val ownerOnly = EnumSet.of(
        PosixFilePermission.OWNER_READ,
        PosixFilePermission.OWNER_WRITE,
    )

    override fun protect(plainBytes: ByteArray): ByteArray = plainBytes

    override fun unprotect(storedBytes: ByteArray): ByteArray = storedBytes

    override fun applyFilePermissions(file: File) {
        runCatching {
            Files.setPosixFilePermissions(file.toPath(), ownerOnly)
        }
    }
}

internal class FileCookieVault(
    private val protector: CookieByteProtector,
    private val vaultFileProvider: () -> File = { File(PlatformPaths.appDataDir, "network/cookies.vault") },
) : SecureCookieVaultBackend {
    companion object {
        private const val TAG = "FileCookieVault"
        private val mapper = jacksonObjectMapper().apply {
            configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    data class VaultEntry(
        val name: String,
        val value: String,
        val domain: String,
        val path: String = "/",
        val expiresAt: Long = -1L,
        val secure: Boolean = false,
        val httpOnly: Boolean = false,
        val hostOnly: Boolean = false,
    ) {
        @get:JsonIgnore
        val storageKey: String get() = "$name\u0000${domain.lowercase()}\u0000$path"
        fun isExpired(now: Long = System.currentTimeMillis()): Boolean = expiresAt in 1..now

        fun toOkHttpCookie(): Cookie {
            val builder = Cookie.Builder()
                .name(name)
                .value(value)
                .path(path)
            if (hostOnly) builder.hostOnlyDomain(domain) else builder.domain(domain)
            if (expiresAt > 0) builder.expiresAt(expiresAt)
            if (secure) builder.secure()
            if (httpOnly) builder.httpOnly()
            return builder.build()
        }

        companion object {
            fun fromOkHttpCookie(cookie: Cookie): VaultEntry = VaultEntry(
                name = cookie.name,
                value = cookie.value,
                domain = cookie.domain,
                path = cookie.path,
                expiresAt = if (cookie.persistent) cookie.expiresAt else -1L,
                secure = cookie.secure,
                httpOnly = cookie.httpOnly,
                hostOnly = cookie.hostOnly,
            )
        }
    }

    private val cache = ConcurrentHashMap<String, VaultEntry>()
    private val isLoaded = AtomicBoolean(false)
    private val isWritePending = AtomicBoolean(false)
    private val writeScheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "cookie-vault-worker").apply { isDaemon = true }
    }

    override fun initialize(): List<Cookie> {
        ensureLoaded()
        return getAllUnexpired()
    }

    private fun ensureLoaded() {
        if (!isLoaded.compareAndSet(false, true)) return
        val file = vaultFileProvider()
        if (!file.exists() || !file.isFile || file.length() == 0L) return

        try {
            val rawBytes = file.readBytes()
            val decryptedBytes = protector.unprotect(rawBytes)
            val json = String(decryptedBytes, StandardCharsets.UTF_8)
            val entries: List<VaultEntry> = mapper.readValue(json)
            val now = System.currentTimeMillis()
            var expiredCount = 0

            entries.forEach { entry ->
                if (!entry.isExpired(now) && !DesktopCookieJar.isBloatCookie(entry.name)) {
                    cache[entry.storageKey] = entry
                } else {
                    expiredCount++
                }
            }

            AppLogger.i("$TAG: Restored ${cache.size} cookies from vault ($expiredCount pruned).")
        } catch (e: Exception) {
            AppLogger.w("$TAG: Failed to read cookie vault: ${e.message}")
        }
    }

    override fun saveCookies(cookies: Collection<Cookie>) {
        ensureLoaded()
        if (cookies.isEmpty()) return
        var changed = false

        cookies.forEach { cookie ->
            if (DesktopCookieJar.isBloatCookie(cookie.name)) return@forEach
            val entry = VaultEntry.fromOkHttpCookie(cookie)
            if (!entry.isExpired()) {
                cache[entry.storageKey] = entry
                changed = true
            }
        }

        if (changed) {
            schedulePersist()
        }
    }

    override fun getAllUnexpired(): List<Cookie> {
        ensureLoaded()
        val now = System.currentTimeMillis()
        return cache.values.filter { !it.isExpired(now) }.map { it.toOkHttpCookie() }
    }

    override fun getClearanceCookie(host: String): Cookie? {
        ensureLoaded()
        val cleanHost = host.lowercase().trim().trimStart('.')
        val now = System.currentTimeMillis()
        return cache.values
            .filter { it.name == "cf_clearance" && !it.isExpired(now) }
            .firstOrNull { cleanHost == it.domain.trimStart('.') || cleanHost.endsWith(".${it.domain.trimStart('.')}") }
            ?.toOkHttpCookie()
    }

    override fun getCookieMapForHost(host: String): Map<String, String> {
        ensureLoaded()
        val cleanHost = host.lowercase().trim().trimStart('.')
        val now = System.currentTimeMillis()
        val result = mutableMapOf<String, String>()

        cache.values.filter { !it.isExpired(now) }.forEach { entry ->
            val d = entry.domain.trimStart('.').lowercase()
            if (cleanHost == d || cleanHost.endsWith(".$d")) {
                result[entry.name] = entry.value
            }
        }
        return result
    }

    override fun removeForHost(host: String) {
        ensureLoaded()
        val cleanHost = host.lowercase().trim().trimStart('.')
        val removed = cache.keys.filter { key ->
            val entry = cache[key] ?: return@filter false
            val d = entry.domain.trimStart('.').lowercase()
            cleanHost == d || cleanHost.endsWith(".$d") || d.endsWith(".$cleanHost")
        }
        if (removed.isNotEmpty()) {
            removed.forEach { cache.remove(it) }
            persistToDiskNow()
        }
    }

    override fun clearAll() {
        ensureLoaded()
        cache.clear()
        persistToDiskNow()
    }

    internal fun flushNow() {
        persistToDiskNow()
    }

    private fun schedulePersist() {
        if (!isWritePending.compareAndSet(false, true)) return
        writeScheduler.schedule({
            isWritePending.set(false)
            persistToDiskNow()
        }, 1, TimeUnit.SECONDS)
    }

    private fun persistToDiskNow() {
        try {
            val now = System.currentTimeMillis()
            val validEntries = cache.values.filter { !it.isExpired(now) }
            val json = mapper.writeValueAsString(validEntries)
            val jsonBytes = json.toByteArray(StandardCharsets.UTF_8)
            val protectedBytes = protector.protect(jsonBytes)

            val target = vaultFileProvider()
            target.parentFile?.mkdirs()
            val tempFile = File(target.parentFile, "${target.name}.tmp")
            tempFile.writeBytes(protectedBytes)
            protector.applyFilePermissions(tempFile)

            if (!tempFile.renameTo(target)) {
                target.delete()
                tempFile.renameTo(target)
            }
            protector.applyFilePermissions(target)
            AppLogger.d("$TAG: Persisted ${validEntries.size} cookies to vault.")
        } catch (e: Exception) {
            AppLogger.e("$TAG: Failed to persist cookies to vault: ${e.message}")
        }
    }
}
