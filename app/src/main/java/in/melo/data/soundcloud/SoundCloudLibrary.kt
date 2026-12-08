/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.soundcloud

import `in`.melo.data.Music
import org.json.JSONObject

/**
 * Signed-in SoundCloud account library talking directly to `api-v2.soundcloud.com`
 * with the long-lived web `oauth_token` (`2-...`).
 */
object SoundCloudLibrary {

    fun fetchLikesPage(userId: Long, nextHref: String? = null, limit: Int = 50): SoundCloudTrackPage {
        val url = nextHref?.takeIf(String::isNotBlank)
            ?: "${SoundCloudClient.API_V2}/users/$userId/track_likes?limit=$limit&access=playable,preview,blocked&linked_partitioning=1"
        val json = JSONObject(SoundCloudClient.apiGet(url, authenticated = true))
        val tracks = SoundCloudCatalog.parseTrackArray(json.optJSONArray("collection"), forceLiked = true)
        val next = json.optString("next_href").takeIf { it.isNotBlank() && it != "null" }
        return SoundCloudTrackPage(tracks, next)
    }

    fun fetchAllLikes(userId: Long, maxPages: Int = 10): List<Music> {
        val all = ArrayList<Music>()
        val seen = HashSet<String>()
        var next: String? = null
        repeat(maxPages) { pageIndex ->
            if (pageIndex > 0 && next == null) return@repeat
            val page = fetchLikesPage(userId, nextHref = next, limit = 50)
            page.tracks.forEach { track -> if (seen.add(track.id)) all.add(track) }
            next = page.nextHref
        }
        return all
    }

    fun setTrackLiked(trackId: Long, liked: Boolean) {
        val userId = SoundCloudAccount.info.value?.id
            ?: throw SoundCloudAuthRequired("Connect a SoundCloud account first.")
        val url = "${SoundCloudClient.API_V2}/users/$userId/track_likes/$trackId"
        if (liked) SoundCloudClient.apiPutEmpty(url) else SoundCloudClient.apiDelete(url)
        SoundCloudTrackMetaStore.updateLiked(trackId, liked)
    }

    /** Returns both created (including private) and liked playlists for the signed-in account, deduplicated. */
    fun fetchAccountPlaylists(userId: Long): List<Music> {
        val result = LinkedHashMap<String, Music>()
        val combinedUrl = "${SoundCloudClient.API_V2}/users/$userId/playlists/liked_and_owned?limit=50&linked_partitioning=1"
        runCatching {
            val json = JSONObject(SoundCloudClient.apiGet(combinedUrl, authenticated = true))
            SoundCloudCatalog.parsePlaylistArray(json.optJSONArray("collection")).forEach { result[it.id] = it }
        }
        if (result.isNotEmpty()) return result.values.toList()

        val ownUrl = "${SoundCloudClient.API_V2}/users/$userId/playlists_without_albums?limit=50&linked_partitioning=1"
        runCatching {
            val json = JSONObject(SoundCloudClient.apiGet(ownUrl, authenticated = true))
            SoundCloudCatalog.parsePlaylistArray(json.optJSONArray("collection")).forEach { result[it.id] = it }
        }
        val likedUrl = "${SoundCloudClient.API_V2}/users/$userId/likes/playlists?limit=50&linked_partitioning=1"
        runCatching {
            val json = JSONObject(SoundCloudClient.apiGet(likedUrl, authenticated = true))
            SoundCloudCatalog.parsePlaylistArray(json.optJSONArray("collection")).forEach { result.putIfAbsent(it.id, it) }
        }
        return result.values.toList()
    }

    fun fetchPlaylist(playlistId: Long): Pair<Music, List<Music>> {
        val url = "${SoundCloudClient.API_V2}/playlists/$playlistId?representation=full&access=playable,preview,blocked"
        val json = JSONObject(SoundCloudClient.apiGet(url, authenticated = true))
        val playlist = SoundCloudCatalog.parsePlaylist(json)
            ?: throw SoundCloudFailure("Invalid SoundCloud playlist $playlistId")
        val tracks = SoundCloudCatalog.hydratePlaylistTracks(json.optJSONArray("tracks"))
        return playlist to tracks
    }
}
