package com.lagradost.common.cache

import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoundedLruCacheTest {

    @Test
    fun `pure LRU cache caps size and refreshes recency on access`() {
        val cache = BoundedLruCache<String, Int>(maxEntries = 3)
        cache.put("a", 1)
        cache.put("b", 2)
        cache.put("c", 3)

        assertEquals(1, cache.getIfValid("a"))
        cache.put("d", 4)

        assertEquals(3, cache.size())
        assertNull(cache.getIfValid("b"))
        assertEquals(1, cache.getIfValid("a"))
        assertEquals(3, cache.getIfValid("c"))
        assertEquals(4, cache.getIfValid("d"))
    }

    @Test
    fun `ttl expires entries on read, snapshot, and prune`() {
        val clock = AtomicLong(1_000L)
        val cache = BoundedLruCache<String, String>(
            maxEntries = 10,
            ttlMs = 5_000L,
            clockMillis = { clock.get() },
        )
        cache.put("k1", "v1")
        clock.addAndGet(3_000L)
        cache.put("k2", "v2")
        assertTrue(cache.containsKey("k1"))

        clock.addAndGet(2_000L) // t = 6000; k1 expired (1000 + 5000)
        assertNull(cache.getIfValid("k1"))
        assertEquals(listOf("v2"), cache.valuesSnapshot())

        clock.addAndGet(3_000L) // t = 9000; k2 expired
        assertEquals(1, cache.pruneExpired())
        assertEquals(0, cache.size())
    }

    @Test
    fun `weight budget evicts oldest entries and invalidate returns count`() {
        val cache = BoundedLruCache<String, ByteArray>(
            maxEntries = 20,
            maxWeightBytes = 10L,
            weigher = { it.size.toLong() },
        )
        cache.put("oversize", ByteArray(11))
        assertEquals(0, cache.size())

        cache.put("p_1", ByteArray(4))
        cache.put("p_2", ByteArray(4))
        cache.put("q_3", ByteArray(4))

        assertNull(cache.getIfValid("p_1"))
        assertEquals(2, cache.size())
        assertFalse(cache.containsKey("p_1"))

        assertEquals(1, cache.invalidate { it.startsWith("p_") })
        assertEquals(1, cache.size())
    }
}
