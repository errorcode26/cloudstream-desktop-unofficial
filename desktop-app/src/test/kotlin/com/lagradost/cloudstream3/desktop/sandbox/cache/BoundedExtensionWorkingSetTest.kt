package com.lagradost.cloudstream3.desktop.sandbox.cache

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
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
}
