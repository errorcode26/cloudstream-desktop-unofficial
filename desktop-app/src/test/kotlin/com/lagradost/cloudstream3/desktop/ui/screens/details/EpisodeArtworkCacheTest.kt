package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.ui.graphics.ImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ImageInfo
import org.junit.jupiter.api.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

class EpisodeArtworkCacheTest {
    @Test
    fun `recently viewed cards survive eviction by pixel cost`() {
        val cache = EpisodeArtworkCache(48)
        val small = ImageBitmap(2, 2)
        val wide = ImageBitmap(4, 2)
        cache.retain("one", small)
        cache.retain("two", small)
        cache.retain("three", small)
        assertSame(small, cache["one"])
        cache.retain("wide", wide)
        assertSame(small, cache["one"])
        assertSame(wide, cache["wide"])
        assertNull(cache["two"])
        assertNull(cache["three"])
    }

    @Test
    fun `oversize and duplicate bakes preserve the existing working set`() {
        val cache = EpisodeArtworkCache(16)
        val first = ImageBitmap(2, 2)
        val duplicate = ImageBitmap(2, 2)
        val large = ImageBitmap(3, 2)
        cache.retain("card", first)
        assertSame(first, cache.retain("card", duplicate))
        assertSame(large, cache.retain("large", large))
        assertNull(cache["large"])
        assertSame(first, cache["card"])
    }

    @Test
    fun `revisiting the last 32 default-size cards is served from cache`() {
        Bitmap().use { source ->
            source.allocPixels(ImageInfo.makeN32Premul(64, 64))
            val cards = (0..32).map { i ->
                requireNotNull(EpisodeCardBaker.getOrBake("cache-test-$i", source, false))
            }
            assertNull(EpisodeCardBaker.getFromCache("cache-test-0", false))
            for (i in 1..32) {
                assertSame(cards[i], EpisodeCardBaker.getOrBake("cache-test-$i", source, false))
            }
        }
    }
}
