package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.desktop.di.AppContainerHolder
import com.lagradost.common.cache.BoundedLruCache
import com.lagradost.common.storage.WatchHistory
import kotlinx.coroutines.flow.Flow
import com.lagradost.cloudstream3.desktop.domain.hero.repository.HeroRepository as DomainHeroRepository

data class HeroMeta(
    val title: String?,
    val backdropUrl: String?,
    val logoUrl: String?,
    val tags: List<String>?,
    val plot: String?,
    val score: String?,
    val year: Int?,
    val type: com.lagradost.cloudstream3.TvType?,
    val contentRating: String?,
    val duration: Int?,
    val cachedAtMs: Long = 0L,
)

internal const val HERO_CACHE_TTL_MS = 24 * 60 * 60 * 1000L // 24 hours

object HeroCache {
    private const val MAX_ENTRIES = 50
    internal var clockMillis: () -> Long = System::currentTimeMillis
    private val cache = BoundedLruCache<String, HeroMeta>(
        maxEntries = MAX_ENTRIES,
        ttlMs = HERO_CACHE_TTL_MS,
        clockMillis = { clockMillis() },
    )

    fun get(key: String): HeroMeta? {
        val meta = cache.getIfValid(key) ?: return null
        if (meta.cachedAtMs > 0L && (clockMillis() - meta.cachedAtMs) >= HERO_CACHE_TTL_MS) {
            cache.remove(key)
            return null
        }
        return meta
    }

    fun put(key: String, meta: HeroMeta) {
        val normalized = if (meta.cachedAtMs > 0L) meta else meta.copy(cachedAtMs = clockMillis())
        cache.put(key, normalized)
    }

    fun remove(key: String) {
        cache.remove(key)
    }

    fun clear() {
        cache.clear()
    }
}

/**
 * Backward-compatible delegation wrapper routing to the DI-managed instance in [AppContainerHolder].
 */
object HeroRepository : DomainHeroRepository {
    typealias HeroUpdate = DomainHeroRepository.HeroUpdate

    private val delegate: DomainHeroRepository
        get() = AppContainerHolder.container.heroRepository

    override fun cleanHeroTitle(title: String): String = delegate.cleanHeroTitle(title)

    override suspend fun prefetchTopHistory(topHistory: List<WatchHistory>, providers: List<MainAPI>) =
        delegate.prefetchTopHistory(topHistory, providers)

    override fun prefetchHeroItem(provider: MainAPI?, item: SearchResponse): Flow<DomainHeroRepository.HeroUpdate> =
        delegate.prefetchHeroItem(provider, item)
}
