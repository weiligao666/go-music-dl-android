package com.gomusicdl.android.engine

/**
 * Thread-safe bounded LRU cache with per-entry TTL expiration.
 * Used to avoid redundant upstream network round-trips for repeated searches
 * and freshly resolved stream URLs while respecting explicit force-refresh bypasses.
 */
class TimedLruCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val ttlMs: Long,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private data class Entry<V>(
        val value: V,
        val storedAtMs: Long,
    )

    private val lock = Any()
    private val map = object : LinkedHashMap<K, Entry<V>>(maxEntries.coerceAtLeast(4), 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean {
            return size > maxEntries.coerceAtLeast(1)
        }
    }

    fun get(key: K): V? {
        val now = clockMs()
        synchronized(lock) {
            val entry = map[key] ?: return null
            if (now - entry.storedAtMs > ttlMs) {
                map.remove(key)
                return null
            }
            return entry.value
        }
    }

    fun put(key: K, value: V) {
        val now = clockMs()
        synchronized(lock) {
            map[key] = Entry(value, now)
        }
    }

    fun invalidate(key: K) {
        synchronized(lock) {
            map.remove(key)
        }
    }

    fun clear() {
        synchronized(lock) {
            map.clear()
        }
    }

    fun size(): Int = synchronized(lock) { map.size }
}
