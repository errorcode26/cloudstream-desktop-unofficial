package com.lagradost.cloudstream3.desktop.sandbox.cache

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

internal enum class MemoryPressure {
    NORMAL,
    SOFT,
    CRITICAL,
}

internal data class WorkingSetMemoryUsage(
    val heapUsedBytes: Long = 0L,
    val heapMaxBytes: Long = 0L,
    val nonHeapUsedBytes: Long = 0L,
    val nonHeapMaxBytes: Long = 0L,
) {
    fun maxRatio(): Double {
        val heapRatio = if (heapMaxBytes > 0L) heapUsedBytes.toDouble() / heapMaxBytes else 0.0
        val nonHeapRatio = if (nonHeapMaxBytes > 0L) nonHeapUsedBytes.toDouble() / nonHeapMaxBytes else 0.0
        return maxOf(heapRatio, nonHeapRatio)
    }

    fun pressureLevel(
        softThreshold: Double,
        criticalThreshold: Double,
    ): MemoryPressure {
        val ratio = maxRatio()
        return when {
            ratio >= criticalThreshold -> MemoryPressure.CRITICAL
            ratio >= softThreshold -> MemoryPressure.SOFT
            else -> MemoryPressure.NORMAL
        }
    }
}

/**
 * Coordinates a fixed-capacity working set of mounted extensions with active-request pinning,
 * primary-extension immunity ordering, and JVM heap/metaspace pressure eviction.
 *
 * All in-flight callers acquire a pin lease before execution so resident extensions are never
 * unloaded mid-request, and only pinned/primary entries survive crash recovery replay.
 */
internal class BoundedExtensionWorkingSet<K : Any>(
    private val maxResidentProvider: () -> Int,
    private val softMemoryRatio: Double = 0.72,
    private val criticalMemoryRatio: Double = 0.85,
    private val softTargetFraction: Double = 0.60,
    private val nanoTimeProvider: () -> Long = System::nanoTime,
) {
    private data class ResidentEntry(
        var lastAccessNanos: Long,
        var pinCount: Int = 0,
        var isPrimary: Boolean = false,
    )

    private val stateLock = Any()
    private val entries = LinkedHashMap<K, ResidentEntry>()
    private val primaryKeys = LinkedHashSet<K>()
    private val keyLocks = ConcurrentHashMap<K, Mutex>()

    fun maxResidentCapacity(): Int = maxResidentProvider().coerceAtLeast(1)

    fun setPrimaryKeys(keys: Collection<K>) {
        synchronized(stateLock) {
            primaryKeys.clear()
            primaryKeys.addAll(keys)
            entries.forEach { (k, entry) ->
                entry.isPrimary = k in primaryKeys
            }
        }
    }

    fun markResident(key: K, isPrimary: Boolean? = null) {
        val now = nanoTimeProvider()
        synchronized(stateLock) {
            if (isPrimary == true) {
                primaryKeys.add(key)
            } else if (isPrimary == false) {
                primaryKeys.remove(key)
            }
            val effectivePrimary = isPrimary ?: (key in primaryKeys)
            val existing = entries[key]
            if (existing != null) {
                existing.lastAccessNanos = now
                existing.isPrimary = effectivePrimary
            } else {
                entries[key] = ResidentEntry(
                    lastAccessNanos = now,
                    pinCount = 0,
                    isPrimary = effectivePrimary,
                )
            }
        }
    }

    fun markUnloaded(key: K) {
        synchronized(stateLock) {
            entries.remove(key)
        }
    }

    fun clear() {
        synchronized(stateLock) {
            entries.clear()
        }
    }

    fun clearPrimaryKeys() {
        synchronized(stateLock) {
            primaryKeys.clear()
            entries.values.forEach { it.isPrimary = false }
        }
    }

    fun isResident(key: K): Boolean = synchronized(stateLock) { key in entries }

    fun residentSize(): Int = synchronized(stateLock) { entries.size }

    fun snapshotResidentKeys(): Set<K> = synchronized(stateLock) { entries.keys.toSet() }

    fun pinCountOf(key: K): Int = synchronized(stateLock) { entries[key]?.pinCount ?: 0 }

    /**
     * Returns only currently pinned or primary active keys for post-crash recovery, preventing
     * evicted session history from triggering recursive OOM crash loops.
     */
    fun keysToRestoreAfterCrash(maxRestore: Int = 2): List<K> {
        val limit = maxRestore.coerceAtLeast(1)
        return synchronized(stateLock) {
            entries.entries
                .asSequence()
                .filter { (key, entry) -> entry.pinCount > 0 || entry.isPrimary || key in primaryKeys }
                .sortedWith(
                    compareByDescending<Map.Entry<K, ResidentEntry>> { it.value.pinCount > 0 }
                        .thenByDescending { it.value.isPrimary || it.key in primaryKeys }
                        .thenByDescending { it.value.lastAccessNanos },
                )
                .map { it.key }
                .take(limit)
                .toList()
        }
    }

    fun selectEvictionVictims(
        excluding: K? = null,
        pressure: MemoryPressure = MemoryPressure.NORMAL,
        targetCount: Int? = null,
    ): List<K> {
        return synchronized(stateLock) {
            val maxCap = maxResidentCapacity()
            val desiredMax = when (pressure) {
                MemoryPressure.CRITICAL -> 0
                MemoryPressure.SOFT -> minOf(
                    targetCount ?: maxCap,
                    maxOf(1, (maxCap * softTargetFraction).toInt()),
                )
                MemoryPressure.NORMAL -> targetCount ?: maxCap
            }

            if (pressure == MemoryPressure.NORMAL && entries.size <= desiredMax) {
                return@synchronized emptyList()
            }

            val candidates = entries.entries
                .asSequence()
                .filter { (key, entry) -> key != excluding && entry.pinCount == 0 }
                .sortedWith(
                    compareBy<Map.Entry<K, ResidentEntry>> { it.value.isPrimary || it.key in primaryKeys }
                        .thenBy { it.value.lastAccessNanos },
                )
                .map { it.key }
                .toList()

            if (pressure == MemoryPressure.CRITICAL) {
                return@synchronized candidates
            }

            val toEvictCount = (entries.size - desiredMax).coerceAtLeast(0)
            candidates.take(toEvictCount)
        }
    }

    suspend fun trimToBudget(
        excluding: K? = null,
        pressure: MemoryPressure = MemoryPressure.NORMAL,
        targetCount: Int? = null,
        onEvict: suspend (K) -> Unit,
    ): List<K> {
        val victims = selectEvictionVictims(
            excluding = excluding,
            pressure = pressure,
            targetCount = targetCount,
        )
        if (victims.isEmpty()) return emptyList()

        val evicted = mutableListOf<K>()
        for (victim in victims) {
            val shouldEvict = synchronized(stateLock) {
                val entry = entries[victim]
                entry != null && entry.pinCount == 0 && victim != excluding
            }
            if (!shouldEvict) continue
            try {
                onEvict(victim)
                markUnloaded(victim)
                evicted.add(victim)
            } catch (_: Throwable) {
                // Leave state coherent on failed unload so subsequent eviction passes can retry.
            }
        }
        return evicted
    }

    private suspend fun prepareSlot(
        key: K,
        ensureMounted: suspend (K) -> Unit,
        onEvict: suspend (K) -> Unit,
        queryMemory: (suspend () -> WorkingSetMemoryUsage?)?,
    ) {
        val maxCap = maxResidentCapacity()
        val pressure = if (queryMemory != null && residentSize() >= 2) {
            runCatching { queryMemory()?.pressureLevel(softMemoryRatio, criticalMemoryRatio) }
                .getOrNull() ?: MemoryPressure.NORMAL
        } else {
            MemoryPressure.NORMAL
        }
        val targetBeforeMount = (maxCap - 1).coerceAtLeast(0)
        trimToBudget(
            excluding = key,
            pressure = pressure,
            targetCount = targetBeforeMount,
            onEvict = onEvict,
        )
        ensureMounted(key)
    }

    suspend fun mountIfNeeded(
        key: K,
        forceReload: Boolean = false,
        ensureMounted: suspend (K) -> Unit,
        onEvict: suspend (K) -> Unit,
        queryMemory: (suspend () -> WorkingSetMemoryUsage?)? = null,
    ) {
        if (!forceReload && isResident(key)) {
            markResident(key)
            return
        }
        val lock = keyLocks.computeIfAbsent(key) { Mutex() }
        lock.withLock {
            if (!forceReload && isResident(key)) {
                markResident(key)
                return@withLock
            }
            prepareSlot(key, ensureMounted, onEvict, queryMemory)
            markResident(key)
        }
    }

    suspend fun <T> withLease(
        key: K,
        ensureMounted: suspend (K) -> Unit,
        onEvict: suspend (K) -> Unit,
        queryMemory: (suspend () -> WorkingSetMemoryUsage?)? = null,
        block: suspend () -> T,
    ): T {
        val acquiredFast = synchronized(stateLock) {
            val entry = entries[key]
            if (entry != null) {
                entry.pinCount++
                entry.lastAccessNanos = nanoTimeProvider()
                true
            } else {
                false
            }
        }

        if (!acquiredFast) {
            val lock = keyLocks.computeIfAbsent(key) { Mutex() }
            lock.withLock {
                val acquiredUnderLock = synchronized(stateLock) {
                    val entry = entries[key]
                    if (entry != null) {
                        entry.pinCount++
                        entry.lastAccessNanos = nanoTimeProvider()
                        true
                    } else {
                        false
                    }
                }
                if (!acquiredUnderLock) {
                    prepareSlot(key, ensureMounted, onEvict, queryMemory)
                    val now = nanoTimeProvider()
                    synchronized(stateLock) {
                        val existing = entries[key]
                        if (existing != null) {
                            existing.pinCount++
                            existing.lastAccessNanos = now
                        } else {
                            entries[key] = ResidentEntry(
                                lastAccessNanos = now,
                                pinCount = 1,
                                isPrimary = key in primaryKeys,
                            )
                        }
                    }
                }
            }
        }

        return try {
            block()
        } finally {
            releaseLease(key)
        }
    }

    private fun releaseLease(key: K) {
        val now = nanoTimeProvider()
        synchronized(stateLock) {
            val entry = entries[key] ?: return
            if (entry.pinCount > 0) {
                entry.pinCount--
            }
            entry.lastAccessNanos = now
        }
    }
}
