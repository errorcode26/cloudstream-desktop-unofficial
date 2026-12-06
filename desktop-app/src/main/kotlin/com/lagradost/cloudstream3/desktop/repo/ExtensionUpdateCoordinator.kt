package com.lagradost.cloudstream3.desktop.repo

import com.fasterxml.jackson.core.type.TypeReference
import com.lagradost.cloudstream3.desktop.init.PluginWarmupState
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Coordinates single-flight per-extension update execution, active-use wait barriers with user toasts,
 * and persistent deterministic/transient failure backoff to prevent update/transpile loops.
 */
internal object ExtensionUpdateCoordinator {

    private const val REJECTION_LEDGER_KEY = "extension_update_rejection_ledger_v1"
    private const val MAX_TRANSIENT_COOLDOWN_MS = 60L * 60L * 1000L
    private const val BASE_TRANSIENT_COOLDOWN_MS = 5L * 60L * 1000L

    data class UpdateFlight(
        val primaryKey: String,
        val aliases: Set<String>,
        val displayName: String,
        val fromVersion: Int,
        val toVersion: Int,
        val completion: CompletableDeferred<Boolean> = CompletableDeferred(),
    )

    data class RejectionRecord(
        val fingerprint: String = "",
        val deterministic: Boolean = false,
        val failureCount: Int = 1,
        val lastAttemptMs: Long = 0L,
        val cooldownUntilMs: Long = 0L,
        val reason: String = "",
    )

    private class ActiveUpdateCoroutineMarker(
        val primaryKey: String,
    ) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<ActiveUpdateCoroutineMarker>
    }

    private val flightGuard = Any()
    private val activeFlightsByKey = HashMap<String, UpdateFlight>()
    private val updateMutexes = ConcurrentHashMap<String, Mutex>()
    private val ledgerLock = Any()

    @Volatile
    internal var timeMillisProvider: () -> Long = System::currentTimeMillis

    fun normalizeIdentity(raw: String): String = raw.trim().lowercase()

    fun jarLookupKey(file: File): String {
        val canonical = try {
            file.canonicalPath
        } catch (_: Throwable) {
            file.absolutePath
        }
        return "jar:${canonical.replace('\\', '/').lowercase()}"
    }

    fun providerLookupKey(providerName: String): String =
        "provider:${normalizeIdentity(providerName)}"

    fun internalLookupKey(internalName: String): String =
        "internal:${normalizeIdentity(internalName)}"

    fun mihonLookupKey(pkgName: String): String =
        "mihon:${normalizeIdentity(pkgName)}"

    fun casLedgerKey(profileId: Int, internalName: String): String =
        "cs3:$profileId:${normalizeIdentity(internalName)}"

    fun mihonLedgerKey(profileId: Int, pkgName: String): String =
        "mihon:$profileId:${normalizeIdentity(pkgName)}"

    fun buildFingerprint(
        version: Int,
        fileHash: String? = null,
        jarHash: String? = null,
        sourceUrl: String = "",
        appVersion: String = "",
        transformerVersion: String = "",
    ): String = listOf(
        version.toString(),
        fileHash.orEmpty().trim().lowercase(),
        jarHash.orEmpty().trim().lowercase(),
        sourceUrl.trim().trimEnd('/'),
        appVersion.trim(),
        transformerVersion.trim(),
    ).joinToString(":")

    /**
     * Runs [block] exclusively for [primaryKey] so concurrent callers join rather than duplicate work,
     * registering all [aliases] while active so user requests wait cleanly for completion.
     */
    suspend fun <T> runUpdateFlight(
        primaryKey: String,
        aliases: Collection<String>,
        displayName: String,
        fromVersion: Int,
        toVersion: Int,
        driveWarmupPill: Boolean = true,
        block: suspend () -> T,
    ): T {
        val normalizedPrimary = normalizeIdentity(primaryKey)
        val mutex = updateMutexes.computeIfAbsent(normalizedPrimary) { Mutex() }
        return mutex.withLock {
            val allKeys = (listOf(normalizedPrimary) + aliases.map(::normalizeIdentity)).toSet()
            val flight = UpdateFlight(
                primaryKey = normalizedPrimary,
                aliases = allKeys,
                displayName = displayName.ifBlank { primaryKey },
                fromVersion = fromVersion,
                toVersion = toVersion,
            )
            synchronized(flightGuard) {
                allKeys.forEach { key -> activeFlightsByKey[key] = flight }
            }
            if (driveWarmupPill && fromVersion != toVersion) {
                PluginWarmupState.setUpdateInstalling(flight.displayName, fromVersion, toVersion)
            }
            var succeeded = false
            try {
                val result = withContext(ActiveUpdateCoroutineMarker(normalizedPrimary)) {
                    block()
                }
                succeeded = result !is Boolean || result
                result
            } finally {
                synchronized(flightGuard) {
                    allKeys.forEach { key ->
                        if (activeFlightsByKey[key] === flight) {
                            activeFlightsByKey.remove(key)
                        }
                    }
                }
                flight.completion.complete(succeeded)
            }
        }
    }

    fun activeFlightFor(lookupKeys: Collection<String>): UpdateFlight? {
        return synchronized(flightGuard) {
            lookupKeys.asSequence()
                .map(::normalizeIdentity)
                .mapNotNull { activeFlightsByKey[it] }
                .firstOrNull { !it.completion.isCompleted }
        }
    }

    /**
     * If any lookup key belongs to an active update flight, notifies [onUpdatingWait] (e.g. toast)
     * and suspends until the update finishes (or [timeoutMs] expires), skipping re-entrant updater calls.
     */
    suspend fun awaitIfUpdating(
        lookupKeys: Collection<String>,
        timeoutMs: Long = 25_000L,
        onUpdatingWait: ((UpdateFlight) -> Unit)? = null,
    ): Boolean {
        if (lookupKeys.isEmpty()) return false
        val currentMarker = currentCoroutineContext()[ActiveUpdateCoroutineMarker]?.primaryKey
        val flight = activeFlightFor(lookupKeys) ?: return false
        if (currentMarker == flight.primaryKey) return false

        onUpdatingWait?.invoke(flight)
        try {
            withTimeoutOrNull(timeoutMs) {
                flight.completion.await()
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
        return true
    }

    fun shouldSkipAutoUpdate(
        ledgerKey: String,
        fingerprint: String,
        force: Boolean,
    ): Boolean {
        if (force) return false
        val record = synchronized(ledgerLock) {
            readLedgerLocked()[ledgerKey]
        } ?: return false
        if (record.fingerprint != fingerprint) return false
        if (record.deterministic) return true
        return timeMillisProvider() < record.cooldownUntilMs
    }

    fun recordFailure(
        ledgerKey: String,
        fingerprint: String,
        error: Throwable,
    ): RejectionRecord {
        val deterministic = ExtensionRetryUtils.isDeterministicFailure(error)
        val now = timeMillisProvider()
        val reason = ExtensionRetryUtils.formatFailureReason(error)
        return synchronized(ledgerLock) {
            val map = readLedgerLocked().toMutableMap()
            val prev = map[ledgerKey]?.takeIf { it.fingerprint == fingerprint }
            val nextCount = (prev?.failureCount ?: 0) + 1
            val cooldownMs = if (deterministic) {
                Long.MAX_VALUE
            } else {
                val shift = (nextCount - 1).coerceIn(0, 4)
                (BASE_TRANSIENT_COOLDOWN_MS shl shift).coerceAtMost(MAX_TRANSIENT_COOLDOWN_MS)
            }
            val updated = RejectionRecord(
                fingerprint = fingerprint,
                deterministic = deterministic,
                failureCount = nextCount,
                lastAttemptMs = now,
                cooldownUntilMs = if (deterministic) Long.MAX_VALUE else now + cooldownMs,
                reason = reason,
            )
            map[ledgerKey] = updated
            writeLedgerLocked(map)
            updated
        }
    }

    fun clearRejection(ledgerKey: String) {
        synchronized(ledgerLock) {
            val map = readLedgerLocked().toMutableMap()
            if (map.remove(ledgerKey) != null) {
                writeLedgerLocked(map)
            }
        }
    }

    internal fun clearAllForTesting() {
        synchronized(flightGuard) {
            activeFlightsByKey.clear()
        }
        synchronized(ledgerLock) {
            DesktopDataStore.removeKey(REJECTION_LEDGER_KEY)
        }
        updateMutexes.clear()
    }

    private fun readLedgerLocked(): Map<String, RejectionRecord> {
        val raw = DesktopDataStore.getKey<String>(REJECTION_LEDGER_KEY) ?: return emptyMap()
        if (raw.isBlank()) return emptyMap()
        return try {
            PluginNetworkClient.mapper.readValue(raw, object : TypeReference<Map<String, RejectionRecord>>() {})
        } catch (e: Exception) {
            AppLogger.d("ExtensionUpdateCoordinator", "Failed reading update rejection ledger: ${e.message}")
            emptyMap()
        }
    }

    private fun writeLedgerLocked(map: Map<String, RejectionRecord>) {
        // Bound ledger size to prevent unbounded DataStore bloat across historical plugins
        val bounded = if (map.size > 200) {
            map.entries.sortedByDescending { it.value.lastAttemptMs }.take(150).associate { it.toPair() }
        } else {
            map
        }
        DesktopDataStore.setKey(REJECTION_LEDGER_KEY, PluginNetworkClient.mapper.writeValueAsString(bounded))
    }
}
