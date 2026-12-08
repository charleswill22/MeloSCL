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
import `in`.melo.data.MusicKind
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer

data class SoundCloudTrackPage(
    val tracks: List<Music>,
    val nextHref: String? = null,
)

data class SoundCloudPlaylistPage(
    val playlists: List<Music>,
    val nextHref: String? = null,
)

data class SoundCloudUserProfile(
    val id: Long,
    val username: String,
    val fullName: String,
    val description: String?,
    val city: String?,
    val countryCode: String?,
    val avatarUrl: String?,
    val permalinkUrl: String?,
    val followersCount: Long,
    val followingsCount: Long,
    val trackCount: Long,
    val playlistCount: Long,
    val likesCount: Long,
    val verified: Boolean,
    val isFollowing: Boolean = false,
) {
    fun asMusic(): Music = Music(
        id = SoundCloudUris.userIdOf(id),
        title = username,
        subtitle = fullName.ifBlank { username },
        kind = MusicKind.Artist,
        imageUrl = avatarUrl,
        note = description.orEmpty(),
    )
}

data class SoundCloudUserPage(
    val users: List<SoundCloudUserProfile>,
    val nextHref: String? = null,
)

sealed interface ResolvedSoundCloud {
    data class Track(val music: Music) : ResolvedSoundCloud
    data class Playlist(val music: Music, val tracks: List<Music>) : ResolvedSoundCloud
    data class User(val profile: SoundCloudUserProfile) : ResolvedSoundCloud
}

/**
 * SoundCloud catalog, search, charts, URL resolution, related tracks, and creator profiles.
 * Ported from MotlySCL (`desktop/src/api/{catalog.rs, users.rs}`).
 */
object SoundCloudCatalog {

    fun searchTracks(query: String, nextHref: String? = null, limit: Int = 25): SoundCloudTrackPage {
        val url = nextHref?.takeIf(String::isNotBlank)
            ?: "${SoundCloudClient.API_V2}/search/tracks?q=${encode(query)}&limit=$limit&linked_partitioning=1"
        val json = JSONObject(SoundCloudClient.apiGet(url))
        val tracks = parseTrackArray(json.optJSONArray("collection"))
        val next = json.optString("next_href").takeIf { it.isNotBlank() && it != "null" }
        return SoundCloudTrackPage(tracks, next)
    }

    fun searchPlaylists(query: String, nextHref: String? = null, limit: Int = 20): SoundCloudPlaylistPage {
        val url = nextHref?.takeIf(String::isNotBlank)
            ?: "${SoundCloudClient.API_V2}/search/playlists_without_albums?q=${encode(query)}&limit=$limit&linked_partitioning=1"
        val json = JSONObject(SoundCloudClient.apiGet(url))
        val playlists = parsePlaylistArray(json.optJSONArray("collection"))
        val next = json.optString("next_href").takeIf { it.isNotBlank() && it != "null" }
        return SoundCloudPlaylistPage(playlists, next)
    }

    fun searchUsers(query: String, nextHref: String? = null, limit: Int = 20): SoundCloudUserPage {
        val url = nextHref?.takeIf(String::isNotBlank)
            ?: "${SoundCloudClient.API_V2}/search/users?q=${encode(query)}&limit=$limit&linked_partitioning=1"
        val json = JSONObject(SoundCloudClient.apiGet(url))
        val arr = json.optJSONArray("collection")
        val users = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let(::parseUserProfile)?.let(::add)
                }
            }
        }
        val next = json.optString("next_href").takeIf { it.isNotBlank() && it != "null" }
        return SoundCloudUserPage(users, next)
    }

    fun fetchRelatedTracks(trackId: Long, limit: Int = 20): List<Music> {
        val url = "${SoundCloudClient.API_V2}/tracks/$trackId/related?limit=$limit"
        val json = JSONObject(SoundCloudClient.apiGet(url))
        return parseTrackArray(json.optJSONArray("collection"))
    }

    fun fetchDiscoverCharts(
        kind: String = "top",
        genre: String = "soundcloud:genres:all-music",
        limit: Int = 30,
    ): List<Music> {
        val url = "${SoundCloudClient.API_V2}/charts?kind=$kind&genre=${encode(genre)}&limit=$limit&linked_partitioning=1"
        val json = JSONObject(SoundCloudClient.apiGet(url))
        val arr = json.optJSONArray("collection") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val trackObj = item.optJSONObject("track") ?: item
                parseTrack(trackObj)?.let(::add)
            }
        }
    }

    /** Hydrates partial track stubs (e.g. from playlists) in batches of 50. */
    fun fetchTracksByIds(ids: List<Long>): List<Music> {
        if (ids.isEmpty()) return emptyList()
        val byId = LinkedHashMap<Long, Music>()
        ids.distinct().chunked(50).forEach { chunk ->
            val url = "${SoundCloudClient.API_V2}/tracks?ids=${chunk.joinToString(",")}"
            val raw = SoundCloudClient.apiGet(url).trim()
            val arr = if (raw.startsWith("[")) JSONArray(raw) else JSONObject(raw).optJSONArray("collection")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val music = parseTrack(obj) ?: continue
                    val id = music.soundCloudTrackId ?: continue
                    byId[id] = music
                }
            }
        }
        return ids.mapNotNull { byId[it] }
    }

    fun resolveUrl(rawUrl: String): ResolvedSoundCloud? {
        if (!SoundCloudUris.isSoundCloudUrl(rawUrl)) return null
        val url = "${SoundCloudClient.API_V2}/resolve?url=${encode(rawUrl.trim())}"
        val json = JSONObject(SoundCloudClient.apiGet(url))
        return when (json.optString("kind").lowercase()) {
            "track" -> parseTrack(json)?.let { ResolvedSoundCloud.Track(it) }
            "playlist" -> {
                val playlistMusic = parsePlaylist(json) ?: return null
                val tracks = hydratePlaylistTracks(json.optJSONArray("tracks"))
                ResolvedSoundCloud.Playlist(playlistMusic, tracks)
            }
            "user" -> parseUserProfile(json)?.let { ResolvedSoundCloud.User(it) }
            else -> null
        }
    }

    fun fetchUserProfile(userId: Long): SoundCloudUserProfile {
        val json = JSONObject(SoundCloudClient.apiGet("${SoundCloudClient.API_V2}/users/$userId"))
        return parseUserProfile(json) ?: throw SoundCloudFailure("Invalid SoundCloud user payload for $userId")
    }

    fun fetchUserTopTracks(userId: Long, limit: Int = 20): List<Music> {
        val url = "${SoundCloudClient.API_V2}/users/$userId/toptracks?limit=$limit&linked_partitioning=1"
        val json = JSONObject(SoundCloudClient.apiGet(url))
        return parseTrackArray(json.optJSONArray("collection"))
    }

    fun fetchUserTracks(userId: Long, nextHref: String? = null, limit: Int = 25): SoundCloudTrackPage {
        val url = nextHref?.takeIf(String::isNotBlank)
            ?: "${SoundCloudClient.API_V2}/users/$userId/tracks?limit=$limit&linked_partitioning=1"
        val json = JSONObject(SoundCloudClient.apiGet(url))
        val tracks = parseTrackArray(json.optJSONArray("collection"))
        val next = json.optString("next_href").takeIf { it.isNotBlank() && it != "null" }
        return SoundCloudTrackPage(tracks, next)
    }

    fun fetchUserPlaylists(userId: Long, limit: Int = 25): List<Music> {
        val url = "${SoundCloudClient.API_V2}/users/$userId/playlists_without_albums?limit=$limit&linked_partitioning=1"
        val json = JSONObject(SoundCloudClient.apiGet(url))
        return parsePlaylistArray(json.optJSONArray("collection"))
    }

    fun setUserFollowed(targetUserId: Long, follow: Boolean) {
        val meId = SoundCloudAccount.info.value?.id
            ?: throw SoundCloudAuthRequired("Connect a SoundCloud account first.")
        val url = "${SoundCloudClient.API_V2}/users/$meId/followings/$targetUserId"
        if (follow) SoundCloudClient.apiPutEmpty(url) else SoundCloudClient.apiDelete(url)
    }

    // Parsing helpers -----------------------------------------------------------------------------

    internal fun parseTrackArray(arr: JSONArray?, forceLiked: Boolean = false): List<Music> {
        if (arr == null) return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val inner = obj.optJSONObject("track") ?: obj
                parseTrack(inner, forceLiked)?.let(::add)
            }
        }
    }

    internal fun parseTrack(raw: JSONObject, forceLiked: Boolean = false): Music? {
        val id = raw.optLong("id", -1L).takeIf { it > 0L } ?: return null
        val title = normalizeNfc(raw.optString("title"))
        if (title.isEmpty()) return null

        val user = raw.optJSONObject("user")
        val publisherArtist = raw.optJSONObject("publisher_metadata")
            ?.optString("artist")
            ?.let(::normalizeNfc)
            ?.takeIf(String::isNotEmpty)
        val uploader = user?.optString("username")?.let(::normalizeNfc)?.takeIf(String::isNotEmpty)
        val artist = publisherArtist ?: uploader ?: "Unknown Artist"
        val artistId = user?.optLong("id", -1L)?.takeIf { it > 0L }

        val rawArt = raw.optString("artwork_url").takeIf { it.isNotBlank() && it != "null" }
            ?: user?.optString("avatar_url")?.takeIf { it.isNotBlank() && it != "null" }
        val artworkUrl = SoundCloudUris.artworkUrl(rawArt, large = true)

        val fullDuration = raw.optLong("full_duration", 0L)
        val duration = raw.optLong("duration", 0L)
        val durationMs = (if (fullDuration > 0L) fullDuration else duration).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

        val policy = raw.optString("policy")
        val monetization = raw.optString("monetization_model")
        val access = raw.optString("access")
        val isGoPlus = policy == "SNIP" ||
            monetization == "SUB_HIGH_TIER" ||
            monetization == "SUB_MID_TIER" ||
            access == "preview" ||
            access == "blocked"

        val liked = forceLiked || raw.optBoolean("user_favorite", false)
        val trackAuth = raw.optString("track_authorization").takeIf { it.isNotBlank() && it != "null" }
        val permalink = raw.optString("permalink_url").takeIf { it.isNotBlank() && it != "null" }

        SoundCloudTrackMetaStore.put(
            SoundCloudTrackMeta(
                trackId = id,
                title = title,
                artist = artist,
                artistId = artistId,
                durationMs = durationMs,
                trackAuthorization = trackAuth,
                permalinkUrl = permalink,
                isGoPlus = isGoPlus,
                liked = liked,
            ),
        )

        return Music(
            id = SoundCloudUris.trackIdOf(id),
            title = title,
            subtitle = artist,
            kind = MusicKind.Track,
            imageUrl = artworkUrl,
            durationMs = durationMs,
            genre = normalizeNfc(raw.optString("genre")),
            ownerUsername = uploader,
        )
    }

    internal fun parsePlaylistArray(arr: JSONArray?): List<Music> {
        if (arr == null) return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val inner = obj.optJSONObject("playlist") ?: obj
                parsePlaylist(inner)?.let(::add)
            }
        }
    }

    internal fun parsePlaylist(raw: JSONObject): Music? {
        val id = raw.optLong("id", -1L).takeIf { it > 0L } ?: return null
        val title = normalizeNfc(raw.optString("title"))
        if (title.isEmpty()) return null
        val user = raw.optJSONObject("user")
        val creator = user?.optString("username")?.let(::normalizeNfc)?.takeIf(String::isNotEmpty) ?: "SoundCloud"
        val rawArt = raw.optString("artwork_url").takeIf { it.isNotBlank() && it != "null" }
            ?: firstTrackArtwork(raw.optJSONArray("tracks"))
            ?: user?.optString("avatar_url")?.takeIf { it.isNotBlank() && it != "null" }
        val trackCount = raw.optInt("track_count", 0)
        return Music(
            id = SoundCloudUris.playlistIdOf(id),
            title = title,
            subtitle = if (trackCount > 0) "$creator · $trackCount" else creator,
            kind = MusicKind.Playlist,
            imageUrl = SoundCloudUris.artworkUrl(rawArt, large = true),
            ownerUsername = creator,
        )
    }

    internal fun hydratePlaylistTracks(rawTracks: JSONArray?): List<Music> {
        if (rawTracks == null || rawTracks.length() == 0) return emptyList()
        val orderedIds = ArrayList<Long>(rawTracks.length())
        val parsedById = HashMap<Long, Music>()
        val missingIds = ArrayList<Long>()
        for (i in 0 until rawTracks.length()) {
            val obj = rawTracks.optJSONObject(i) ?: continue
            val id = obj.optLong("id", -1L).takeIf { it > 0L } ?: continue
            orderedIds.add(id)
            val parsed = parseTrack(obj)
            if (parsed != null) {
                parsedById[id] = parsed
            } else {
                missingIds.add(id)
            }
        }
        if (missingIds.isNotEmpty()) {
            fetchTracksByIds(missingIds).forEach { track ->
                track.soundCloudTrackId?.let { parsedById[it] = track }
            }
        }
        return orderedIds.mapNotNull { parsedById[it] }
    }

    internal fun parseUserProfile(raw: JSONObject): SoundCloudUserProfile? {
        val id = raw.optLong("id", -1L).takeIf { it > 0L } ?: return null
        val username = normalizeNfc(raw.optString("username")).ifEmpty { "User $id" }
        return SoundCloudUserProfile(
            id = id,
            username = username,
            fullName = normalizeNfc(raw.optString("full_name")),
            description = raw.optString("description").takeIf { it.isNotBlank() && it != "null" }?.let(::normalizeNfc),
            city = raw.optString("city").takeIf { it.isNotBlank() && it != "null" }?.let(::normalizeNfc),
            countryCode = raw.optString("country_code").takeIf { it.isNotBlank() && it != "null" },
            avatarUrl = SoundCloudUris.artworkUrl(raw.optString("avatar_url"), large = true),
            permalinkUrl = raw.optString("permalink_url").takeIf { it.isNotBlank() && it != "null" },
            followersCount = raw.optLong("followers_count", 0L),
            followingsCount = raw.optLong("followings_count", 0L),
            trackCount = raw.optLong("track_count", 0L),
            playlistCount = raw.optLong("playlist_count", 0L),
            likesCount = raw.optLong("likes_count", 0L),
            verified = raw.optBoolean("verified", false),
        )
    }

    private fun firstTrackArtwork(tracks: JSONArray?): String? {
        if (tracks == null) return null
        for (i in 0 until tracks.length()) {
            val obj = tracks.optJSONObject(i) ?: continue
            val art = obj.optString("artwork_url").takeIf { it.isNotBlank() && it != "null" }
            if (art != null) return art
        }
        return null
    }

    internal fun normalizeNfc(raw: String?): String =
        if (raw.isNullOrBlank()) "" else Normalizer.normalize(raw.trim(), Normalizer.Form.NFC)

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
