package com.lagradost.cloudstream3.desktop.sandbox.cache

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BoundedExtensionWorkingSetTest {

    @Test
    fun `LRU evicts oldest idle extension when capacity reached`() = runBlocking {
        val clock = AtomicLong(1_000L)
        val workingSet = BoundedExtensionWorkingSet<String>(
            maxResidentProvider = { 3 },
            nanoTimeProvider = { clock.addAndGet(1_000L) },
        )

        val mounted = mutableListOf<String>()
        val evicted = mutableListOf<String>()

        suspend fun mount(key: String) {
            mounted.add(key)
        }

        suspend fun evict(key: String) {
            evicted.add(key)
        }

        workingSet.mountIfNeeded("ext-a", ensureMounted = ::mount, onEvict = ::evict)
        workingSet.mountIfNeeded("ext-b", ensureMounted = ::mount, onEvict = ::evict)
        workingSet.mountIfNeeded("ext-c", ensureMounted = ::mount, onEvict = ::evict)

        assertEquals(setOf("ext-a", "ext-b", "ext-c"), workingSet.snapshotResidentKeys())
        assertTrue(evicted.isEmpty())

        // Touch ext-a so ext-b becomes the oldest idle entry
        workingSet.mountIfNeeded("ext-a", ensureMounted = ::mount, onEvict = ::evict)

        workingSet.mountIfNeeded("ext-d", ensureMounted = ::mount, onEvict = ::evict)

        assertEquals(listOf("ext-b"), evicted)
        assertEquals(setOf("ext-a", "ext-c", "ext-d"), workingSet.snapshotResidentKeys())
        assertFalse(workingSet.isResident("ext-b"))
    }

    @Test
    fun `primary active extension and pinned entries resist eviction`() = runBlocking {
        val clock = AtomicLong(1_000L)
        val workingSet = BoundedExtensionWorkingSet<String>(
            maxResidentProvider = { 3 },
            nanoTimeProvider = { clock.addAndGet(1_000L) },
        )

        val evicted = mutableListOf<String>()
        workingSet.setPrimaryKeys(listOf("primary-ext"))

        workingSet.mountIfNeeded("primary-ext", ensureMounted = {}, onEvict = { evicted.add(it) })
        workingSet.mountIfNeeded("idle-ext", ensureMounted = {}, onEvict = { evicted.add(it) })

        workingSet.withLease(
            key = "pinned-ext",
            ensureMounted = {},
            onEvict = { evicted.add(it) },
        ) {
            assertEquals(1, workingSet.pinCountOf("pinned-ext"))
            workingSet.mountIfNeeded("new-ext", ensureMounted = {}, onEvict = { evicted.add(it) })
        }

        assertEquals(0, workingSet.pinCountOf("pinned-ext"))
        assertEquals(listOf("idle-ext"), evicted)
        assertTrue(workingSet.isResident("primary-ext"))
        assertTrue(workingSet.isResident("pinned-ext"))
        assertTrue(workingSet.isResident("new-ext"))
    }

    @Test
    fun `memory pressure triggers proportional soft and aggressive critical reclamation`() = runBlocking {
        val clock = AtomicLong(1_000L)
        val workingSet = BoundedExtensionWorkingSet<String>(
            maxResidentProvider = { 6 },
            softMemoryRatio = 0.72,
            criticalMemoryRatio = 0.85,
            softTargetFraction = 0.50,
            nanoTimeProvider = { clock.addAndGet(1_000L) },
        )

        val evicted = mutableListOf<String>()
        listOf("e1", "e2", "e3", "e4").forEach {
            workingSet.mountIfNeeded(it, ensureMounted = {}, onEvict = { k -> evicted.add(k) })
        }

        val softUsage = WorkingSetMemoryUsage(
            heapUsedBytes = 75L,
            heapMaxBytes = 100L,
            nonHeapUsedBytes = 50L,
            nonHeapMaxBytes = 100L,
        )
        assertEquals(MemoryPressure.SOFT, softUsage.pressureLevel(0.72, 0.85))

        workingSet.trimToBudget(
            pressure = MemoryPressure.SOFT,
            onEvict = { k -> evicted.add(k) },
        )
        assertEquals(3, workingSet.residentSize())
        assertEquals(listOf("e1"), evicted)

        workingSet.trimToBudget(
            pressure = MemoryPressure.CRITICAL,
            onEvict = { k -> evicted.add(k) },
        )
        assertEquals(0, workingSet.residentSize())
        assertEquals(listOf("e1", "e2", "e3", "e4"), evicted)
    }

    @Test
    fun `evicted extension remounts transparently on next lease and crash recovery skips evicted history`() = runBlocking {
        val clock = AtomicLong(1_000L)
        val workingSet = BoundedExtensionWorkingSet<String>(
            maxResidentProvider = { 2 },
            nanoTimeProvider = { clock.addAndGet(1_000L) },
        )

        workingSet.setPrimaryKeys(listOf("active-home"))
        val mounts = mutableListOf<String>()
        val unloads = mutableListOf<String>()

        workingSet.mountIfNeeded("active-home", ensureMounted = { mounts.add(it) }, onEvict = { unloads.add(it) })
        workingSet.mountIfNeeded("ext-two", ensureMounted = { mounts.add(it) }, onEvict = { unloads.add(it) })
        workingSet.mountIfNeeded("ext-three", ensureMounted = { mounts.add(it) }, onEvict = { unloads.add(it) })

        assertEquals(listOf("ext-two"), unloads)
        assertFalse(workingSet.isResident("ext-two"))

        val leaseResult = workingSet.withLease(
            key = "ext-two",
            ensureMounted = { mounts.add(it) },
            onEvict = { unloads.add(it) },
        ) {
            "ok:${workingSet.pinCountOf("ext-two")}"
        }
        assertEquals("ok:1", leaseResult)
        assertEquals(0, workingSet.pinCountOf("ext-two"))
        assertTrue(workingSet.isResident("ext-two"))
        assertEquals(listOf("active-home"), workingSet.keysToRestoreAfterCrash(maxRestore = 2))
    }

    @Test
    fun `idle TTL sweep evicts unused extensions and eventually drains idle primaries to zero`() = runBlocking {
        val now = AtomicLong(1_000_000L)
        val policy = IdleEvictionPolicy(
            nonPrimaryIdleTtlNs = TimeUnit.MINUTES.toNanos(5),
            primaryTrimIdleTtlNs = TimeUnit.MINUTES.toNanos(10),
            primaryDrainAllIdleTtlNs = TimeUnit.MINUTES.toNanos(20),
            maxHotPrimariesWhenIdle = 1,
        )
        val workingSet = BoundedExtensionWorkingSet<String>(
            maxResidentProvider = { 6 },
            nanoTimeProvider = { now.get() },
            idlePolicyProvider = { policy },
        )
        workingSet.setPrimaryKeys(listOf("prim-1", "prim-2"))

        val evicted = mutableListOf<String>()
        workingSet.mountIfNeeded("prim-1", ensureMounted = {}, onEvict = { evicted.add(it) })
        now.addAndGet(TimeUnit.SECONDS.toNanos(10))
        workingSet.mountIfNeeded("prim-2", ensureMounted = {}, onEvict = { evicted.add(it) })
        now.addAndGet(TimeUnit.SECONDS.toNanos(10))
        workingSet.mountIfNeeded("adhoc-1", ensureMounted = {}, onEvict = { evicted.add(it) })

        // At +5m10s: adhoc-1 passed non-primary 5m TTL, while primaries stay warm
        now.addAndGet(TimeUnit.MINUTES.toNanos(5) + TimeUnit.SECONDS.toNanos(10))
        val firstSweep = workingSet.evictIdleEntries(nowNanos = now.get(), onEvict = { evicted.add(it) })
        assertEquals(listOf("adhoc-1"), firstSweep.evictedKeys)
        assertEquals(setOf("prim-1", "prim-2"), workingSet.snapshotResidentKeys())

        // At +10m relative to prim-1: oldest primary (prim-1) trims down leaving 1 hot primary (prim-2)
        now.addAndGet(TimeUnit.MINUTES.toNanos(6))
        val secondSweep = workingSet.evictIdleEntries(nowNanos = now.get(), onEvict = { evicted.add(it) })
        assertEquals(listOf("prim-1"), secondSweep.evictedKeys)
        assertEquals(setOf("prim-2"), workingSet.snapshotResidentKeys())

        // At +20m relative to newest access: last primary drains to 0 so worker releases all extension RAM
        now.addAndGet(TimeUnit.MINUTES.toNanos(20))
        val thirdSweep = workingSet.evictIdleEntries(nowNanos = now.get(), onEvict = { evicted.add(it) })
        assertEquals(listOf("prim-2"), thirdSweep.evictedKeys)
        assertEquals(0, workingSet.residentSize())
    }

    @Test
    fun `dynamic capacity estimator tightens limits from worker metaspace footprint and host RAM`() = runBlocking {
        val workingSet = BoundedExtensionWorkingSet<String>(maxResidentProvider = { 9 })
        val mib = 1024L * 1024L

        // Sample empty worker baseline (40 MiB metaspace)
        workingSet.estimateDynamicCapacity(
            WorkingSetMemoryUsage(heapUsedBytes = 32 * mib, heapMaxBytes = 512 * mib, nonHeapUsedBytes = 40 * mib, nonHeapMaxBytes = 256 * mib),
        )

        workingSet.mountIfNeeded("ext-1", ensureMounted = {}, onEvict = {})
        workingSet.mountIfNeeded("ext-2", ensureMounted = {}, onEvict = {})

        // Two heavy extensions consuming +100 MiB over 40 MiB baseline -> ~50 MiB each.
        // Soft 72% ceiling of 256 MiB (~184 MiB) leaves ~144 MiB headroom => fit drops dynamically to 2!
        val heavyCap = workingSet.estimateDynamicCapacity(
            WorkingSetMemoryUsage(heapUsedBytes = 120 * mib, heapMaxBytes = 512 * mib, nonHeapUsedBytes = 140 * mib, nonHeapMaxBytes = 256 * mib),
        )
        assertEquals(2, heavyCap)

        // System RAM tiers use unified adaptive desktop budgets
        assertEquals(3, DesktopExtensionMemoryBudget.baseMaxResident(isMihon = false, totalRamBytes = 8L * 1024 * 1024 * 1024))
        assertEquals(5, DesktopExtensionMemoryBudget.baseMaxResident(isMihon = false, totalRamBytes = 16L * 1024 * 1024 * 1024))
        assertEquals(7, DesktopExtensionMemoryBudget.baseMaxResident(isMihon = false, totalRamBytes = 32L * 1024 * 1024 * 1024))
        assertEquals(2, DesktopExtensionMemoryBudget.baseMaxResident(isMihon = true, totalRamBytes = 8L * 1024 * 1024 * 1024))
        assertEquals(3, DesktopExtensionMemoryBudget.baseMaxResident(isMihon = true, totalRamBytes = 16L * 1024 * 1024 * 1024))
        assertEquals(5, DesktopExtensionMemoryBudget.baseMaxResident(isMihon = true, totalRamBytes = 32L * 1024 * 1024 * 1024))
    }

    @Test
    fun `exclusive drain waits for active lease before swap and blocks new leases until done`() = runBlocking {
        val workingSet = BoundedExtensionWorkingSet<String>(maxResidentProvider = { 4 })
        workingSet.mountIfNeeded("ext-swap", ensureMounted = {}, onEvict = {})

        val leaseStarted = CompletableDeferred<Unit>()
        val finishLease = CompletableDeferred<Unit>()
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())

        val activeJob = async(Dispatchers.Default) {
            workingSet.withLease("ext-swap", ensureMounted = {}, onEvict = {}) {
                events.add("lease1-start")
                leaseStarted.complete(Unit)
                finishLease.await()
                events.add("lease1-end")
            }
        }
        leaseStarted.await()

        val drainEntered = CompletableDeferred<Unit>()
        val drainJob = async(Dispatchers.Default) {
            workingSet.withExclusiveDrain("ext-swap", drainTimeoutMs = 3_000L) {
                drainEntered.complete(Unit)
                events.add("drain-swap")
            }
        }

        // Give drainJob scheduler room to acquire the lock and block on active pin release
        kotlinx.coroutines.delay(50L)
        assertFalse(drainEntered.isCompleted)
        finishLease.complete(Unit)
        activeJob.await()
        drainJob.await()

        assertEquals(listOf("lease1-start", "lease1-end", "drain-swap"), events)
    }

    @Test
    fun `idle worker shutdown clock waits until empty beyond grace and resets on activity`() = runBlocking {
        val clockNs = AtomicLong(0L)
        val workingSet = BoundedExtensionWorkingSet<String>(
            maxResidentProvider = { 2 },
            nanoTimeProvider = { clockNs.get() },
        )

        val graceNs = DesktopExtensionMemoryBudget.IDLE_WORKER_SHUTDOWN_GRACE_NS
        assertEquals(TimeUnit.SECONDS.toNanos(60), graceNs)
        assertEquals(TimeUnit.SECONDS.toNanos(90), DesktopExtensionMemoryBudget.DEFAULT_IDLE_POLICY.nonPrimaryIdleTtlNs)
        assertEquals(TimeUnit.MINUTES.toNanos(3), DesktopExtensionMemoryBudget.DEFAULT_IDLE_POLICY.primaryTrimIdleTtlNs)
        assertEquals(TimeUnit.MINUTES.toNanos(5), DesktopExtensionMemoryBudget.DEFAULT_IDLE_POLICY.primaryDrainAllIdleTtlNs)

        workingSet.mountIfNeeded("ext-1", ensureMounted = {}, onEvict = {})
        assertFalse(workingSet.shouldShutdownIdleWorker(graceNs))

        workingSet.markUnloaded("ext-1")
        // Already marked empty at t = 0; still within 60s grace
        clockNs.set(TimeUnit.SECONDS.toNanos(59))
        assertFalse(workingSet.shouldShutdownIdleWorker(graceNs))

        // External active consumer cancels shutdown countdown
        assertFalse(workingSet.shouldShutdownIdleWorker(graceNs, externalActiveCount = 1))
        assertFalse(workingSet.shouldShutdownIdleWorker(graceNs)) // Restarted clock at 59s

        clockNs.set(TimeUnit.SECONDS.toNanos(118))
        assertFalse(workingSet.shouldShutdownIdleWorker(graceNs))

        clockNs.set(TimeUnit.SECONDS.toNanos(119))
        assertTrue(workingSet.shouldShutdownIdleWorker(graceNs))
    }
}
