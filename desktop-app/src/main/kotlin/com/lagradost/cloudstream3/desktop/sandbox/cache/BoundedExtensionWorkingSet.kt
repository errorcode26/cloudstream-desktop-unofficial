package com.lagradost.cloudstream3.desktop.sandbox.cache

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.management.ManagementFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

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

internal data class IdleEvictionPolicy(
    val nonPrimaryIdleTtlNs: Long,
    val primaryTrimIdleTtlNs: Long,
    val primaryDrainAllIdleTtlNs: Long,
    val maxHotPrimariesWhenIdle: Int = 1,
)

internal data class IdleSweepResult<K>(
    val evictedKeys: List<K>,
    val pressure: MemoryPressure,
    val maxRatio: Double,
    val remainingResident: Int,
)

/**
 * Derives desktop baseline working-set limits and idle eviction TTLs from host RAM and user mode.
 */
internal object DesktopExtensionMemoryBudget {
    private const val GIB = 1024L * 1024L * 1024L

    val DEFAULT_IDLE_POLICY = IdleEvictionPolicy(
        nonPrimaryIdleTtlNs = TimeUnit.SECONDS.toNanos(90),
        primaryTrimIdleTtlNs = TimeUnit.MINUTES.toNanos(3),
        primaryDrainAllIdleTtlNs = TimeUnit.MINUTES.toNanos(5),
        maxHotPrimariesWhenIdle = 1,
    )

    val IDLE_WORKER_SHUTDOWN_GRACE_NS: Long = TimeUnit.SECONDS.toNanos(60)

    fun totalSystemRamBytes(): Long {
        val osBean = runCatching { ManagementFactory.getOperatingSystemMXBean() }.getOrNull()
        val sunRam = runCatching {
            (osBean as? com.sun.management.OperatingSystemMXBean)?.totalMemorySize
        }.getOrNull()
        if (sunRam != null && sunRam > 0L) return sunRam
        return (Runtime.getRuntime().maxMemory().coerceAtLeast(512L * 1024L * 1024L)) * 4L
    }

    fun baseMaxResident(
        isMihon: Boolean,
        totalRamBytes: Long = totalSystemRamBytes(),
    ): Int {
        val ramGiB = (totalRamBytes / GIB).coerceAtLeast(2L)
        return if (isMihon) {
            when {
                ramGiB <= 8L -> 2
                ramGiB <= 16L -> 3
                else -> 5
            }
        } else {
            when {
                ramGiB <= 8L -> 3
                ramGiB <= 16L -> 5
                else -> 7
            }
        }
    }
}

/**
 * Coordinates an adaptive working set of mounted extensions with active-request pinning,
 * live worker heap/metaspace capacity calibration, idle TTL eviction, and exclusive drain barriers.
 */
internal class BoundedExtensionWorkingSet<K : Any>(
    private val maxResidentProvider: () -> Int,
    private val softMemoryRatio: Double = 0.72,
    private val criticalMemoryRatio: Double = 0.85,
    private val softTargetFraction: Double = 0.60,
    private val nanoTimeProvider: () -> Long = System::nanoTime,
    private val elevatedMemoryRatio: Double = 0.55,
    private val idlePolicyProvider: () -> IdleEvictionPolicy = { DesktopExtensionMemoryBudget.DEFAULT_IDLE_POLICY },
) {
    private data class ResidentEntry(
        var lastAccessNanos: Long,
        var pinCount: Int = 0,
        var isPrimary: Boolean = false,
    )

    private class LockEntry(
        val mutex: Mutex = Mutex(),
        var refs: Int = 0,
    )

    private val stateLock = Any()
    private val entries = LinkedHashMap<K, ResidentEntry>()
    private val primaryKeys = LinkedHashSet<K>()
    private val pendingMountKeys = LinkedHashSet<K>()
    private val drainingKeys = LinkedHashSet<K>()
    private val drainWaiters = HashMap<K, MutableList<CompletableDeferred<Unit>>>()

    private val lockPoolGuard = Any()
    private val keyLocks = HashMap<K, LockEntry>()

    private var baselineNonHeapBytes: Long = 0L
    private var emptySinceNanos: Long? = null

    private suspend inline fun <T> withKeyLock(key: K, block: () -> T): T {
        val entry = synchronized(lockPoolGuard) {
            keyLocks.getOrPut(key) { LockEntry() }.also { it.refs++ }
        }
        try {
            return entry.mutex.withLock { block() }
        } finally {
            synchronized(lockPoolGuard) {
                entry.refs--
                if (entry.refs <= 0) {
                    keyLocks.remove(key, entry)
                }
            }
        }
    }

    private suspend inline fun tryWithKeyLock(key: K, block: () -> Unit): Boolean {
        val entry = synchronized(lockPoolGuard) {
            keyLocks.getOrPut(key) { LockEntry() }.also { it.refs++ }
        }
        var acquired = false
        try {
            acquired = entry.mutex.tryLock()
            if (!acquired) return false
            try {
                block()
            } finally {
                entry.mutex.unlock()
            }
            return true
        } finally {
            synchronized(lockPoolGuard) {
                entry.refs--
                if (entry.refs <= 0) {
                    keyLocks.remove(key, entry)
                }
            }
        }
    }

    fun maxResidentCapacity(): Int = maxResidentProvider().coerceAtLeast(1)

    internal fun estimateDynamicCapacity(
        usage: WorkingSetMemoryUsage?,
        baseMax: Int = maxResidentCapacity(),
    ): Int {
        if (usage == null) return baseMax
        val capFromMeta = synchronized(stateLock) {
            updateBaselineLocked(usage)
            val count = entries.size
            if (count >= 2 && usage.nonHeapMaxBytes > 0L && usage.nonHeapUsedBytes > baselineNonHeapBytes) {
                val perExtBytes = ((usage.nonHeapUsedBytes - baselineNonHeapBytes) / count)
                    .coerceAtLeast(8L * 1024L * 1024L)
                val softCeiling = ((usage.nonHeapMaxBytes * softMemoryRatio).toLong() - baselineNonHeapBytes)
                    .coerceAtLeast(perExtBytes)
                (softCeiling / perExtBytes).toInt().coerceAtLeast(1)
            } else {
                baseMax
            }
        }
        val boundedBase = minOf(baseMax, capFromMeta).coerceAtLeast(1)
        val ratio = usage.maxRatio()
        return when {
            ratio >= criticalMemoryRatio -> 0
            ratio >= softMemoryRatio -> minOf(boundedBase, maxOf(1, (boundedBase * softTargetFraction).toInt()))
            ratio >= elevatedMemoryRatio -> minOf(boundedBase, maxOf(2, (boundedBase * 2) / 3))
            else -> boundedBase
        }
    }

    private fun updateBaselineLocked(usage: WorkingSetMemoryUsage) {
        if (usage.nonHeapUsedBytes <= 0L) return
        if (entries.isEmpty()) {
            baselineNonHeapBytes = usage.nonHeapUsedBytes
        } else if (baselineNonHeapBytes == 0L || usage.nonHeapUsedBytes < baselineNonHeapBytes) {
            baselineNonHeapBytes = usage.nonHeapUsedBytes
        }
    }

    private fun signalDrainWaitersLocked(key: K) {
        val waiters = drainWaiters.remove(key) ?: return
        waiters.forEach { it.complete(Unit) }
    }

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
            emptySinceNanos = null
        }
    }

    fun markUnloaded(key: K) {
        synchronized(stateLock) {
            entries.remove(key)
            pendingMountKeys.remove(key)
            signalDrainWaitersLocked(key)
            if (entries.isEmpty() && pendingMountKeys.isEmpty()) {
                if (emptySinceNanos == null) emptySinceNanos = nanoTimeProvider()
            }
        }
    }

    fun clear() {
        synchronized(stateLock) {
            entries.clear()
            pendingMountKeys.clear()
            baselineNonHeapBytes = 0L
            emptySinceNanos = null
            drainWaiters.values.flatten().forEach { it.complete(Unit) }
            drainWaiters.clear()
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

    fun totalPins(): Int = synchronized(stateLock) { entries.values.sumOf { it.pinCount } }

    fun resetIdleShutdownClock() {
        synchronized(stateLock) {
            emptySinceNanos = null
        }
    }

    fun shouldShutdownIdleWorker(
        graceNs: Long,
        externalActiveCount: Int = 0,
    ): Boolean {
        val now = nanoTimeProvider()
        synchronized(stateLock) {
            if (entries.isNotEmpty() || pendingMountKeys.isNotEmpty() || externalActiveCount > 0) {
                emptySinceNanos = null
                return false
            }
            val since = emptySinceNanos
            if (since == null) {
                emptySinceNanos = now
                return false
            }
            return (now - since) >= graceNs.coerceAtLeast(0L)
        }
    }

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
            tryWithKeyLock(victim) {
                val shouldEvict = synchronized(stateLock) {
                    val entry = entries[victim]
                    entry != null && entry.pinCount == 0 && victim != excluding && victim !in pendingMountKeys
                }
                if (!shouldEvict) return@tryWithKeyLock
                try {
                    onEvict(victim)
                    markUnloaded(victim)
                    evicted.add(victim)
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    // Leave state coherent on failed unload so subsequent eviction passes can retry.
                }
            }
        }
        return evicted
    }

    /**
     * Reclaims extensions whose idle duration exceeds policy TTLs or whose worker memory footprint
     * now warrants a tighter working set, without ever interrupting pinned or primary-hot entries.
     */
    suspend fun evictIdleEntries(
        nowNanos: Long = nanoTimeProvider(),
        onEvict: suspend (K) -> Unit,
        queryMemory: (suspend () -> WorkingSetMemoryUsage?)? = null,
    ): IdleSweepResult<K> {
        val usage = if (residentSize() > 0 && queryMemory != null) {
            runCatching { queryMemory() }.getOrNull()
        } else {
            null
        }
        val ratio = usage?.maxRatio() ?: 0.0
        val policy = idlePolicyProvider()
        val underElevated = ratio >= elevatedMemoryRatio
        val nonPrimaryTtl = if (underElevated) (policy.nonPrimaryIdleTtlNs / 2L).coerceAtLeast(TimeUnit.MINUTES.toNanos(1)) else policy.nonPrimaryIdleTtlNs
        val primaryTrimTtl = if (underElevated) (policy.primaryTrimIdleTtlNs / 2L).coerceAtLeast(TimeUnit.MINUTES.toNanos(2)) else policy.primaryTrimIdleTtlNs
        val drainAllTtl = if (underElevated) (policy.primaryDrainAllIdleTtlNs / 2L).coerceAtLeast(TimeUnit.MINUTES.toNanos(4)) else policy.primaryDrainAllIdleTtlNs

        val idleVictims = synchronized(stateLock) {
            val allUnpinned = entries.entries.filter { it.value.pinCount == 0 && it.key !in pendingMountKeys }
            val result = mutableListOf<K>()

            // 1. All unpinned non-primary extensions past idle TTL
            allUnpinned
                .asSequence()
                .filter { (key, entry) -> !entry.isPrimary && key !in primaryKeys }
                .filter { (_, entry) -> (nowNanos - entry.lastAccessNanos) >= nonPrimaryTtl }
                .sortedBy { it.value.lastAccessNanos }
                .forEach { result.add(it.key) }

            // 2. Idle primary extensions: drain down to 1 hot primary after trim TTL,
            //    or drain completely to 0 after full app inactivity threshold.
            val primaryEntries = allUnpinned
                .asSequence()
                .filter { (key, entry) -> entry.isPrimary || key in primaryKeys }
                .sortedByDescending { it.value.lastAccessNanos }
                .toList()

            val anyPinned = entries.values.any { it.pinCount > 0 }
            val newestPrimaryAccess = primaryEntries.firstOrNull()?.value?.lastAccessNanos
            val drainAllPrimaries = !anyPinned && newestPrimaryAccess != null &&
                (nowNanos - newestPrimaryAccess) >= drainAllTtl

            if (drainAllPrimaries) {
                primaryEntries.asReversed().forEach { result.add(it.key) }
            } else {
                primaryEntries
                    .drop(policy.maxHotPrimariesWhenIdle.coerceAtLeast(0))
                    .asReversed()
                    .filter { (_, entry) -> (nowNanos - entry.lastAccessNanos) >= primaryTrimTtl }
                    .forEach { result.add(it.key) }
            }
            result.distinct()
        }

        val evicted = mutableListOf<K>()
        for (victim in idleVictims) {
            tryWithKeyLock(victim) {
                val stillIdle = synchronized(stateLock) {
                    val entry = entries[victim]
                    entry != null && entry.pinCount == 0 && victim !in pendingMountKeys
                }
                if (!stillIdle) return@tryWithKeyLock
                try {
                    onEvict(victim)
                    markUnloaded(victim)
                    evicted.add(victim)
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                }
            }
        }

        val dynamicCap = estimateDynamicCapacity(usage)
        val pressure = usage?.pressureLevel(softMemoryRatio, criticalMemoryRatio) ?: MemoryPressure.NORMAL
        if (residentSize() > dynamicCap || pressure == MemoryPressure.CRITICAL) {
            evicted.addAll(
                trimToBudget(
                    pressure = if (dynamicCap == 0) MemoryPressure.CRITICAL else MemoryPressure.NORMAL,
                    targetCount = dynamicCap,
                    onEvict = onEvict,
                ),
            )
        }

        return IdleSweepResult(
            evictedKeys = evicted,
            pressure = pressure,
            maxRatio = ratio,
            remainingResident = residentSize(),
        )
    }

    private suspend fun prepareSlot(
        key: K,
        ensureMounted: suspend (K) -> Unit,
        onEvict: suspend (K) -> Unit,
        queryMemory: (suspend () -> WorkingSetMemoryUsage?)?,
    ) {
        val usage = if (queryMemory != null && residentSize() >= 1) {
            runCatching { queryMemory() }.getOrNull()
        } else {
            null
        }
        val dynamicCap = estimateDynamicCapacity(usage)
        val pressure = usage?.pressureLevel(softMemoryRatio, criticalMemoryRatio) ?: MemoryPressure.NORMAL
        val pendingOthers = synchronized(stateLock) {
            pendingMountKeys.add(key)
            pendingMountKeys.count { it != key && it !in entries }
        }
        try {
            val targetBeforeMount = (dynamicCap - 1 - pendingOthers).coerceAtLeast(0)
            trimToBudget(
                excluding = key,
                pressure = pressure,
                targetCount = targetBeforeMount,
                onEvict = onEvict,
            )
            ensureMounted(key)
        } finally {
            synchronized(stateLock) {
                pendingMountKeys.remove(key)
            }
        }
    }

    suspend fun mountIfNeeded(
        key: K,
        forceReload: Boolean = false,
        ensureMounted: suspend (K) -> Unit,
        onEvict: suspend (K) -> Unit,
        queryMemory: (suspend () -> WorkingSetMemoryUsage?)? = null,
    ) {
        if (!forceReload) {
            val touched = synchronized(stateLock) {
                if (key in entries && key !in drainingKeys) {
                    entries[key]?.lastAccessNanos = nanoTimeProvider()
                    true
                } else {
                    false
                }
            }
            if (touched) return
        }
        withKeyLock(key) {
            if (!forceReload && isResident(key)) {
                markResident(key)
                return@withKeyLock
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
            if (entry != null && key !in drainingKeys) {
                entry.pinCount++
                entry.lastAccessNanos = nanoTimeProvider()
                true
            } else {
                false
            }
        }

        if (!acquiredFast) {
            withKeyLock(key) {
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
                        emptySinceNanos = null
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

    /**
     * Blocks new leases for [key], waits up to [drainTimeoutMs] for active request pins on [key]
     * to drain to zero, and runs [block] exclusively (for hot-swaps or explicit unloads).
     */
    suspend fun <T> withExclusiveDrain(
        key: K,
        drainTimeoutMs: Long = 4_000L,
        block: suspend () -> T,
    ): T = withKeyLock(key) {
        synchronized(stateLock) {
            drainingKeys.add(key)
        }
        try {
            val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(drainTimeoutMs.coerceAtLeast(0L))
            while (true) {
                val waiter = synchronized(stateLock) {
                    val entry = entries[key]
                    if (entry == null || entry.pinCount <= 0) {
                        null
                    } else {
                        CompletableDeferred<Unit>().also { d ->
                            drainWaiters.getOrPut(key) { mutableListOf() }.add(d)
                        }
                    }
                } ?: break

                val remainingMs = TimeUnit.NANOSECONDS.toMillis((deadlineNs - System.nanoTime()).coerceAtLeast(0L))
                if (remainingMs <= 0L) break
                val drained = withTimeoutOrNull(remainingMs) { waiter.await() }
                if (drained == null) break
            }
            block()
        } finally {
            synchronized(stateLock) {
                drainingKeys.remove(key)
                signalDrainWaitersLocked(key)
            }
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
            if (entry.pinCount == 0) {
                signalDrainWaitersLocked(key)
            }
        }
    }
}
