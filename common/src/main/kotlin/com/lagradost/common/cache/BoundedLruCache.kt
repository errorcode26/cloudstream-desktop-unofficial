package com.lagradost.common.cache

/**
 * Thread-safe bounded LRU cache with optional per-entry TTL and byte-weight cap.
 * Setting [ttlMs] to [Long.MAX_VALUE] disables time-based expiration.
 */
class BoundedLruCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val ttlMs: Long = Long.MAX_VALUE,
    private val maxWeightBytes: Long = Long.MAX_VALUE,
    private val weigher: (V) -> Long = { 1L },
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {
    private data class CacheEntry<V>(
        val value: V,
        val weight: Long,
        val expiresAtMs: Long,
    )

    private val lock = Any()
    private val map = LinkedHashMap<K, CacheEntry<V>>(maxEntries.coerceIn(8, 256), 0.75f, true)
    private var totalWeightBytes: Long = 0L

    fun getIfValid(key: K): V? {
        val now = clockMillis()
        synchronized(lock) {
            val entry = map[key] ?: return null
            if (isExpired(entry, now)) {
                map.remove(key)
                totalWeightBytes = (totalWeightBytes - entry.weight).coerceAtLeast(0L)
                return null
            }
            return entry.value
        }
    }

    fun getOrPut(key: K, factory: () -> V): V {
        getIfValid(key)?.let { return it }
        val fresh = factory()
        put(key, fresh)
        return fresh
    }

    fun put(key: K, value: V) {
        val now = clockMillis()
        val weight = weigher(value).coerceAtLeast(1L)
        if (weight > maxWeightBytes) return
        val expiresAt = if (ttlMs == Long.MAX_VALUE) Long.MAX_VALUE else now + ttlMs

        synchronized(lock) {
            val prev = map.remove(key)
            if (prev != null) {
                totalWeightBytes = (totalWeightBytes - prev.weight).coerceAtLeast(0L)
            }
            map[key] = CacheEntry(
                value = value,
                weight = weight,
                expiresAtMs = expiresAt,
            )
            totalWeightBytes += weight
            trimLocked()
        }
    }

    fun remove(key: K): V? {
        synchronized(lock) {
            val removed = map.remove(key) ?: return null
            totalWeightBytes = (totalWeightBytes - removed.weight).coerceAtLeast(0L)
            return removed.value
        }
    }

    fun containsKey(key: K): Boolean = getIfValid(key) != null

    fun invalidate(predicate: (K) -> Boolean): Int {
        var removed = 0
        synchronized(lock) {
            val it = map.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (predicate(entry.key)) {
                    totalWeightBytes = (totalWeightBytes - entry.value.weight).coerceAtLeast(0L)
                    it.remove()
                    removed++
                }
            }
        }
        return removed
    }

    fun pruneExpired(): Int {
        if (ttlMs == Long.MAX_VALUE) return 0
        val now = clockMillis()
        var pruned = 0
        synchronized(lock) {
            val it = map.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (isExpired(entry.value, now)) {
                    totalWeightBytes = (totalWeightBytes - entry.value.weight).coerceAtLeast(0L)
                    it.remove()
                    pruned++
                }
            }
        }
        return pruned
    }

    fun valuesSnapshot(): List<V> {
        val now = clockMillis()
        synchronized(lock) {
            val result = ArrayList<V>(map.size)
            val it = map.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (isExpired(entry.value, now)) {
                    totalWeightBytes = (totalWeightBytes - entry.value.weight).coerceAtLeast(0L)
                    it.remove()
                } else {
                    result.add(entry.value.value)
                }
            }
            return result
        }
    }

    fun clear() {
        synchronized(lock) {
            map.clear()
            totalWeightBytes = 0L
        }
    }

    fun size(): Int = synchronized(lock) { map.size }

    private fun isExpired(entry: CacheEntry<V>, nowMs: Long): Boolean =
        entry.expiresAtMs != Long.MAX_VALUE && nowMs >= entry.expiresAtMs

    private fun trimLocked() {
        val it = map.entries.iterator()
        while ((map.size > maxEntries || totalWeightBytes > maxWeightBytes) && it.hasNext()) {
            val eldest = it.next()
            totalWeightBytes = (totalWeightBytes - eldest.value.weight).coerceAtLeast(0L)
            it.remove()
        }
    }
}
