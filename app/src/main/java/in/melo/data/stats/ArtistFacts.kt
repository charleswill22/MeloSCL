/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.stats

import `in`.melo.data.scrobbling.LastFm
import `in`.melo.data.youtube.YouTubePages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** A genre and the part of the listening that fell under it; [share] is 0 to 1 of the listening with a known genre. */
data class GenreShare(val name: String, val ms: Long, val share: Float)

/** The genres of a period and how much of the listening they are based on, 0 to 1. */
data class GenreBreakdown(val genres: List<GenreShare>, val coverage: Float)

private val NOISE_TAGS = setOf(
    "seen live", "favorites", "favourites", "favorite", "favourite", "albums i own", "male vocalists", "female vocalists",
    "male vocalist", "female vocalist", "all", "under 2000 listeners", "spotify",
)

/** The tags worth showing as genres for [artist]: the most used ones, without tags that name no style. */
internal fun usefulTags(artist: String, tags: List<Pair<String, Int>>, limit: Int = 3): List<String> {
    val own = artist.trim().lowercase(Locale.ROOT)
    val top = tags.firstOrNull()?.second ?: return emptyList()
    return tags.asSequence()
        .map { it.first.trim().lowercase(Locale.ROOT) to it.second }
        .filter { (name, count) -> name.isNotEmpty() && name !in NOISE_TAGS && name != own && count * 4 >= top }
        .map { it.first }.distinct().take(limit).toList()
}

/**
 * Splits each artist's listening time evenly over its genres and adds it up by genre. Artists with no known
 * genre are left out and lower [GenreBreakdown.coverage], so the screen can say how much the chart rests on.
 */
fun genreBreakdown(artists: List<RankedItem>, tagsOf: Map<String, List<String>>, totalMs: Long, limit: Int = 8): GenreBreakdown {
    val byGenre = HashMap<String, Long>()
    var known = 0L
    artists.forEach { artist ->
        val tags = tagsOf[artist.title.trim().lowercase(Locale.ROOT)].orEmpty()
        if (tags.isEmpty() || artist.ms <= 0) return@forEach
        known += artist.ms
        tags.forEach { tag -> byGenre.merge(tag, artist.ms / tags.size, Long::plus) }
    }
    val genres = byGenre.entries.sortedByDescending { it.value }.take(limit).map { (name, ms) ->
        GenreShare(name.replace(Regex("(^|[ \\-])(\\p{L})")) { it.groupValues[1] + it.groupValues[2].uppercase(Locale.ROOT) }, ms,
            if (known > 0) ms.toFloat() / known else 0f)
    }
    return GenreBreakdown(genres, if (totalMs > 0) (known.toFloat() / totalMs).coerceIn(0f, 1f) else 0f)
}

/**
 * What is known about artists beyond their name: a picture and their genres, each looked up once and kept in
 * `artist-facts.json`. A lookup that found nothing is remembered for [RETRY_MS] so it is not asked again at
 * every visit; one that failed (no network) is not remembered at all. Only artist names are ever sent.
 */
class ArtistFacts(private val file: File) {
    private val lock = Any()
    private var loaded = false
    private val entries = HashMap<String, Entry>()

    private class Entry(var photo: String? = null, var photoAt: Long = 0, var tags: List<String>? = null, var tagsAt: Long = 0)

    private fun key(name: String) = name.trim().lowercase(Locale.ROOT)

    private fun load() {
        if (loaded) return
        loaded = true
        runCatching {
            val root = JSONObject(file.readText())
            root.keys().forEach { name ->
                val o = root.getJSONObject(name)
                entries[name] = Entry(
                    photo = o.optString("photo").ifEmpty { null }, photoAt = o.optLong("photoAt"),
                    tags = o.optJSONArray("tags")?.let { a -> (0 until a.length()).map(a::getString) }, tagsAt = o.optLong("tagsAt"),
                )
            }
        }
    }

    private fun save() {
        runCatching {
            val root = JSONObject()
            entries.forEach { (name, e) ->
                root.put(name, JSONObject().put("photo", e.photo ?: "").put("photoAt", e.photoAt)
                    .apply { e.tags?.let { put("tags", JSONArray(it)) } }.put("tagsAt", e.tagsAt))
            }
            file.parentFile?.mkdirs()
            file.writeText(root.toString())
        }
    }

    /** The pictures already known for [names], by lower-case name. */
    fun photos(names: List<String>): Map<String, String> = synchronized(lock) {
        load()
        names.mapNotNull { n -> entries[key(n)]?.photo?.let { key(n) to it } }.toMap()
    }

    /** The genres already known for [names], by lower-case name; an artist without any is absent. */
    fun genres(names: List<String>): Map<String, List<String>> = synchronized(lock) {
        load()
        names.mapNotNull { n -> entries[key(n)]?.tags?.takeIf { it.isNotEmpty() }?.let { key(n) to it } }.toMap()
    }

    /** Looks up the pictures of [names] not yet known. Returns whether anything new was found. Call off the main thread. */
    suspend fun resolvePhotos(names: List<String>, now: Long = System.currentTimeMillis()): Boolean = withContext(Dispatchers.IO) {
        var found = false
        names.forEach { name ->
            val k = key(name)
            val due = synchronized(lock) { load(); entries[k].let { it == null || it.photo == null && now - it.photoAt > RETRY_MS } }
            if (!due || k.isEmpty()) return@forEach
            val result = runCatching { YouTubePages.searchArtist(name)?.imageUrl }
            if (result.isFailure) return@forEach
            synchronized(lock) {
                val e = entries.getOrPut(k) { Entry() }
                e.photo = result.getOrNull(); e.photoAt = now
                if (e.photo != null) found = true
                save()
            }
        }
        found
    }

    /** Looks up the genres of [names] not yet known with [lastFm], gently. Returns whether anything new was found. */
    suspend fun resolveGenres(names: List<String>, lastFm: LastFm, now: Long = System.currentTimeMillis()): Boolean = withContext(Dispatchers.IO) {
        var found = false
        names.forEach { name ->
            val k = key(name)
            val due = synchronized(lock) { load(); entries[k].let { it?.tags == null || it.tags!!.isEmpty() && now - it.tagsAt > RETRY_MS } }
            if (!due || k.isEmpty()) return@forEach
            val result = lastFm.artistTopTags(name)
            if (result.isFailure) return@forEach
            synchronized(lock) {
                val e = entries.getOrPut(k) { Entry() }
                e.tags = usefulTags(name, result.getOrThrow()); e.tagsAt = now
                if (e.tags!!.isNotEmpty()) found = true
                save()
            }
            delay(REQUEST_GAP_MS)
        }
        found
    }

    /** Forgets every picture and genre. */
    fun clear() = synchronized(lock) { entries.clear(); loaded = true; file.delete() }

    companion object {
        private const val RETRY_MS = 14L * 24 * 60 * 60 * 1000
        private const val REQUEST_GAP_MS = 250L
    }
}
