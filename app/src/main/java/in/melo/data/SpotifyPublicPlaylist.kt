/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data

import `in`.melo.data.youtube.YouTubeMusic
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

/** A Spotify playlist id from an open.spotify.com link or a `spotify:playlist:` URI. */
fun spotifyPlaylistId(input: String): String? {
    val text = input.trim()
    canonicalMusicUri(text)?.takeIf { it.startsWith("spotify:playlist:") }?.let { return it.substringAfterLast(':') }
    val url = text.toHttpUrlOrNull() ?: return null
    if (!url.host.endsWith("spotify.com") && url.host != "spotify.link") return null
    val segments = url.pathSegments
    val id = segments.getOrNull(segments.indexOf("playlist") + 1).takeIf { segments.contains("playlist") } ?: return null
    return id.takeIf { canonicalMusicUri("spotify:playlist:$it") != null }
}

/**
 * Reads a public Spotify playlist without an account, from the page Spotify serves for embedding it.
 * That page lists the first 100 tracks; with an account, the whole playlist is read natively.
 */
internal object SpotifyPublicPlaylist {
    /** [subtitle] is the page's byline: an album's artist, empty when the page gives none. */
    data class Content(val name: String, val imageUrl: String?, val tracks: List<Music>, val subtitle: String = "")

    fun read(id: String): Content = readEntity("playlist", id)

    /** Public embed metadata is also enough to match a shared Spotify track in YouTube Music. */
    fun readTrack(id: String): Music? = readEntity("track", id).tracks.firstOrNull()

    fun readEntity(kind: String, id: String): Content {
        require(kind in setOf("track", "album", "artist", "playlist"))
        require(canonicalMusicUri("spotify:$kind:$id") != null)
        val request = Request.Builder().url("https://open.spotify.com/embed/$kind/$id")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
            .build()
        val html = YouTubeMusic.http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Spotify answered ${response.code}.")
            response.body?.string().orEmpty()
        }
        return parse(html, kind) ?: throw IOException("This Spotify playlist could not be read.")
    }

    internal fun parse(html: String, kind: String = "playlist"): Content? {
        val data = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1) ?: return null
        val entity = JSONObject(data).optJSONObject("props")?.optJSONObject("pageProps")?.optJSONObject("state")
            ?.optJSONObject("data")?.optJSONObject("entity") ?: return null
        val list = entity.optJSONArray("trackList")
        val tracks = (0 until (list?.length() ?: 0)).mapNotNull { list?.optJSONObject(it) }.mapNotNull { row ->
            val uri = row.optString("uri")
            spotifyLocalTrack(uri) ?: canonicalMusicUri(uri)?.takeIf { it.startsWith("spotify:track:") }?.let { id ->
                // Playlist rows normally carry no art; read it when the page does supply one.
                val art = spotifyArtwork(row.optString("image").takeIf(String::isNotBlank))
                    ?: spotifyArtwork(row.optJSONObject("coverArt")?.optJSONArray("sources")?.optJSONObject(0)?.optString("url"))
                Music(id = id, title = row.optString("title"), subtitle = row.optString("subtitle"), kind = MusicKind.Track,
                    imageUrl = art, durationMs = row.optInt("duration"))
            }
        }
        val sources = entity.optJSONObject("coverArt")?.optJSONArray("sources")
        val name = entity.optString("name").ifBlank { entity.optString("title") }
        // Track and album embeds have no coverArt: their art is under visualIdentity.image.
        val visual = entity.optJSONObject("visualIdentity")?.optJSONArray("image")
        val image = spotifyArtwork(sources?.optJSONObject(0)?.optString("url")?.takeIf(String::isNotBlank))
            ?: (0 until (visual?.length() ?: 0)).mapNotNull { visual?.optJSONObject(it) }
                .maxByOrNull { it.optInt("maxWidth") * it.optInt("maxHeight") }
                ?.optString("url")?.takeIf(String::isNotBlank)?.let(::spotifyArtwork)
        val subtitle = entity.optString("subtitle")
        val directTrack = entity.optString("uri").takeIf { it.startsWith("spotify:track:") }
            ?.let(::canonicalMusicUri)?.let { id ->
                Music(id = id, title = name, subtitle = subtitle, kind = MusicKind.Track,
                    imageUrl = image, durationMs = entity.optInt("duration"))
            }
        // Every track of an album shares its cover, and album rows carry none of their own.
        val listed = if (kind == "album") tracks.map { if (it.imageUrl == null) it.copy(imageUrl = image) else it } else tracks
        return Content(name, image, listed.ifEmpty { listOfNotNull(directTrack) }, subtitle)
    }
}
