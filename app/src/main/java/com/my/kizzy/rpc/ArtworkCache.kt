package com.my.kizzy.rpc

/**
 * Mirrored artwork, by source URL.
 *
 * Bounded, where it used to keep every cover of a listening session for the life
 * of the process. A failed mirror is remembered for a while too: before, every
 * push for that track (each seek, each pause and resume) asked Discord again.
 */
internal class ArtworkCache(
    private val capacity: Int = 256,
    private val failureTtlMs: Long = 10 * 60_000L,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val hits = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean = size > capacity
    }
    private val misses = object : LinkedHashMap<String, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>): Boolean = size > capacity
    }

    suspend fun getOrFetch(key: String, fetch: suspend () -> String?): String? {
        synchronized(this) {
            hits[key]?.let { return it }
            val failedAt = misses[key]
            if (failedAt != null) {
                if (clock() - failedAt < failureTtlMs) return null
                misses.remove(key)
            }
        }
        // Outside the lock: fetch is a network call, and a cancellation passes through it.
        val fetched = fetch()
        synchronized(this) {
            if (fetched != null) hits[key] = fetched else misses[key] = clock()
        }
        return fetched
    }

    companion object {
        val shared = ArtworkCache()
    }
}
