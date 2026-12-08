package com.lagradost.cloudstream3.desktop.sandbox.mihon

import com.lagradost.common.cache.BoundedLruCache
import com.lagradost.mihon.ipc.MihonChapterDto
import com.lagradost.mihon.ipc.MihonFilterDto
import com.lagradost.mihon.ipc.MihonImageBytesDto
import com.lagradost.mihon.ipc.MihonMangaDto
import com.lagradost.mihon.ipc.MihonMangasPageDto
import com.lagradost.mihon.ipc.MihonPageDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.util.concurrent.ConcurrentHashMap

internal typealias TimedLruCache<K, V> = BoundedLruCache<K, V>

/**
 * In-memory bounded LRU + TTL cache for Mihon catalog, manga details, chapter lists, page lists,
 * and decoded page images so back/forward navigation stays instantaneous without redundant worker RPCs.
 */
object MihonResponseCache {
    @Volatile
    internal var clockMillis: () -> Long = System::currentTimeMillis
        set(value) {
            field = value
            rebuildCaches()
        }

    data class CatalogKey(
        val sourceId: Long,
        val feedType: String,
        val query: String,
        val filtersSignature: Int,
        val page: Int,
    )

    data class MangaKey(
        val sourceId: Long,
        val mangaUrl: String,
    )

    data class ChapterKey(
        val sourceId: Long,
        val chapterUrl: String,
    )

    data class ImageKey(
        val sourceId: Long,
        val url: String,
        val headersSignature: Int,
    )

    private const val CATALOG_TTL_MS = 5 * 60_000L
    private const val FILTERS_TTL_MS = 30 * 60_000L
    private const val DETAILS_TTL_MS = 10 * 60_000L
    private const val CHAPTERS_TTL_MS = 5 * 60_000L
    private const val PAGES_TTL_MS = 10 * 60_000L
    private const val IMAGE_TTL_MS = 15 * 60_000L
    private const val IMAGE_BUDGET_BYTES = 48L * 1024L * 1024L

    @Volatile private var catalogCache = newCatalogCache()
    @Volatile private var filtersCache = newFiltersCache()
    @Volatile private var detailsCache = newDetailsCache()
    @Volatile private var chaptersCache = newChaptersCache()
    @Volatile private var pagesCache = newPagesCache()
    @Volatile private var imageCache = newImageCache()
    private val inflight = ConcurrentHashMap<Any, Deferred<Any?>>()

    private fun newCatalogCache() = TimedLruCache<CatalogKey, MihonMangasPageDto>(
        maxEntries = 48,
        ttlMs = CATALOG_TTL_MS,
        clockMillis = { clockMillis() },
    )

    private fun newFiltersCache() = TimedLruCache<Long, List<MihonFilterDto>>(
        maxEntries = 32,
        ttlMs = FILTERS_TTL_MS,
        clockMillis = { clockMillis() },
    )

    private fun newDetailsCache() = TimedLruCache<MangaKey, MihonMangaDto>(
        maxEntries = 64,
        ttlMs = DETAILS_TTL_MS,
        clockMillis = { clockMillis() },
    )

    private fun newChaptersCache() = TimedLruCache<MangaKey, List<MihonChapterDto>>(
        maxEntries = 64,
        ttlMs = CHAPTERS_TTL_MS,
        clockMillis = { clockMillis() },
    )

    private fun newPagesCache() = TimedLruCache<ChapterKey, List<MihonPageDto>>(
        maxEntries = 48,
        ttlMs = PAGES_TTL_MS,
        clockMillis = { clockMillis() },
    )

    private fun newImageCache() = TimedLruCache<ImageKey, MihonImageBytesDto>(
        maxEntries = 120,
        ttlMs = IMAGE_TTL_MS,
        maxWeightBytes = IMAGE_BUDGET_BYTES,
        weigher = { dto -> ((dto.base64Data.length * 3L) / 4L).coerceAtLeast(1024L) },
        clockMillis = { clockMillis() },
    )

    private fun rebuildCaches() {
        catalogCache = newCatalogCache()
        filtersCache = newFiltersCache()
        detailsCache = newDetailsCache()
        chaptersCache = newChaptersCache()
        pagesCache = newPagesCache()
        imageCache = newImageCache()
        inflight.clear()
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <K : Any, V : Any> getOrFetch(
        cache: TimedLruCache<K, V>,
        key: K,
        forceRefresh: Boolean,
        fetcher: suspend () -> V,
    ): V {
        if (!forceRefresh) {
            cache.getIfValid(key)?.let { return it }
            val existing = inflight[key]
            if (existing != null && existing.isActive) {
                try {
                    return existing.await() as V
                } catch (e: CancellationException) {
                    if (!currentCoroutineContext().isActive) throw e
                }
            }
        }
        return coroutineScope {
            val job = async {
                val fresh = fetcher()
                cache.put(key, fresh)
                fresh
            }
            inflight[key] = job
            try {
                job.await()
            } finally {
                inflight.remove(key, job)
            }
        }
    }

    suspend fun getOrFetchCatalog(
        sourceId: Long,
        feedType: String,
        query: String = "",
        filters: List<MihonFilterDto>? = null,
        page: Int = 1,
        forceRefresh: Boolean = false,
        fetcher: suspend () -> MihonMangasPageDto,
    ): MihonMangasPageDto = getOrFetch(
        cache = catalogCache,
        key = CatalogKey(sourceId, feedType, query, filters?.hashCode() ?: 0, page),
        forceRefresh = forceRefresh,
        fetcher = fetcher,
    )

    suspend fun getOrFetchFilters(
        sourceId: Long,
        forceRefresh: Boolean = false,
        fetcher: suspend () -> List<MihonFilterDto>,
    ): List<MihonFilterDto> = getOrFetch(
        cache = filtersCache,
        key = sourceId,
        forceRefresh = forceRefresh,
        fetcher = fetcher,
    )

    suspend fun getOrFetchMangaDetails(
        sourceId: Long,
        mangaUrl: String,
        forceRefresh: Boolean = false,
        fetcher: suspend () -> MihonMangaDto,
    ): MihonMangaDto = getOrFetch(
        cache = detailsCache,
        key = MangaKey(sourceId, mangaUrl),
        forceRefresh = forceRefresh,
        fetcher = fetcher,
    )

    suspend fun getOrFetchChapterList(
        sourceId: Long,
        mangaUrl: String,
        forceRefresh: Boolean = false,
        fetcher: suspend () -> List<MihonChapterDto>,
    ): List<MihonChapterDto> = getOrFetch(
        cache = chaptersCache,
        key = MangaKey(sourceId, mangaUrl),
        forceRefresh = forceRefresh,
        fetcher = fetcher,
    )

    suspend fun getOrFetchPageList(
        sourceId: Long,
        chapterUrl: String,
        forceRefresh: Boolean = false,
        fetcher: suspend () -> List<MihonPageDto>,
    ): List<MihonPageDto> = getOrFetch(
        cache = pagesCache,
        key = ChapterKey(sourceId, chapterUrl),
        forceRefresh = forceRefresh,
        fetcher = fetcher,
    )

    suspend fun getOrFetchImage(
        sourceId: Long?,
        url: String,
        headers: Map<String, String> = emptyMap(),
        forceRefresh: Boolean = false,
        fetcher: suspend () -> MihonImageBytesDto,
    ): MihonImageBytesDto = getOrFetch(
        cache = imageCache,
        key = ImageKey(sourceId ?: -1L, url, headers.hashCode()),
        forceRefresh = forceRefresh,
        fetcher = fetcher,
    )

    fun invalidateManga(sourceId: Long, mangaUrl: String) {
        val mKey = MangaKey(sourceId, mangaUrl)
        detailsCache.invalidate { it == mKey }
        chaptersCache.invalidate { it == mKey }
    }

    fun invalidateSourceCatalog(sourceId: Long) {
        catalogCache.invalidate { it.sourceId == sourceId }
        filtersCache.invalidate { it == sourceId }
    }

    fun invalidateChapter(sourceId: Long, chapterUrl: String) {
        pagesCache.invalidate { it == ChapterKey(sourceId, chapterUrl) }
    }

    fun invalidateImage(sourceId: Long?, url: String, headers: Map<String, String> = emptyMap()) {
        val target = ImageKey(sourceId ?: -1L, url, headers.hashCode())
        imageCache.invalidate { it == target }
    }

    fun clearAll() {
        catalogCache.clear()
        filtersCache.clear()
        detailsCache.clear()
        chaptersCache.clear()
        pagesCache.clear()
        imageCache.clear()
        inflight.clear()
    }
}
