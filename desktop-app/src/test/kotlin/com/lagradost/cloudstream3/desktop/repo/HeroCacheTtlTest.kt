package com.lagradost.cloudstream3.desktop.repo

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HeroCacheTtlTest {

    @AfterEach
    fun tearDown() {
        HeroCache.clockMillis = System::currentTimeMillis
        HeroCache.clear()
    }

    @Test
    fun `HeroCache expires stale entries past HERO_CACHE_TTL_MS and bounds size`() {
        val clock = AtomicLong(10_000_000L)
        HeroCache.clockMillis = { clock.get() }
        HeroCache.clear()

        val sample = HeroMeta(
            title = "Sample Show",
            backdropUrl = null,
            logoUrl = null,
            tags = emptyList(),
            plot = null,
            score = null,
            year = 2025,
            type = null,
            contentRating = null,
            duration = null,
            cachedAtMs = 0L,
        )
        HeroCache.put("fresh", sample)
        assertNotNull(HeroCache.get("fresh"))

        clock.addAndGet(HERO_CACHE_TTL_MS + 1L)
        assertNull(HeroCache.get("fresh"))

        // Exceed 50 max entries to verify LRU bounding
        for (i in 0 until 65) {
            HeroCache.put("item_$i", sample.copy(title = "Item $i", cachedAtMs = clock.get()))
        }
        assertNull(HeroCache.get("item_0"))
        assertEquals("Item 64", HeroCache.get("item_64")?.title)
    }
}
