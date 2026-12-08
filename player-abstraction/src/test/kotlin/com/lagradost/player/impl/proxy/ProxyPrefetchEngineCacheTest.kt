package com.lagradost.player.impl.proxy

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProxyPrefetchEngineCacheTest {

    @AfterEach
    fun tearDown() {
        ProxyPrefetchEngine.clearMediaCaches()
    }

    @Test
    fun `cleanupSegmentCache evicts expired and oversized init segment caches`() {
        val baseTime = 1_000_000L
        ProxyPrefetchEngine.initSegmentCache["expired"] =
            InitCacheEntry(ByteArray(4), baseTime - ProxyPrefetchEngine.INIT_CACHE_TTL_MS - 1L)
        ProxyPrefetchEngine.rawInitSegmentCache["expired_raw"] =
            InitCacheEntry(ByteArray(4), baseTime - ProxyPrefetchEngine.INIT_CACHE_TTL_MS - 1L)

        for (i in 0 until 70) {
            val ts = baseTime + i
            ProxyPrefetchEngine.initSegmentCache["k_$i"] = InitCacheEntry(ByteArray(4), ts)
            ProxyPrefetchEngine.rawInitSegmentCache["rk_$i"] = InitCacheEntry(ByteArray(4), ts)
        }

        ProxyPrefetchEngine.cleanupSegmentCache(nowMs = baseTime + 100L)

        assertFalse(ProxyPrefetchEngine.initSegmentCache.containsKey("expired"))
        assertFalse(ProxyPrefetchEngine.rawInitSegmentCache.containsKey("expired_raw"))
        assertTrue(ProxyPrefetchEngine.initSegmentCache.size <= 48)
        assertTrue(ProxyPrefetchEngine.rawInitSegmentCache.size <= 48)
        assertTrue(ProxyPrefetchEngine.initSegmentCache.containsKey("k_69"))
        assertTrue(ProxyPrefetchEngine.rawInitSegmentCache.containsKey("rk_69"))
    }
}
