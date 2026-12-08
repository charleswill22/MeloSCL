/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.soundcloud

import android.net.Uri
import `in`.melo.data.Music
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

const val SC_TRACK_PREFIX = "sc:track:"
const val SC_PLAYLIST_PREFIX = "sc:playlist:"
const val SC_USER_PREFIX = "sc:user:"
const val SC_LIKES_ID = "sc:likes"

val Music.isSoundCloudTrack: Boolean get() = id.startsWith(SC_TRACK_PREFIX)
val Music.soundCloudTrackId: Long? get() = id.takeIf { it.startsWith(SC_TRACK_PREFIX) }?.removePrefix(SC_TRACK_PREFIX)?.toLongOrNull()
val Music.isSoundCloudPlaylist: Boolean get() = id.startsWith(SC_PLAYLIST_PREFIX)
val Music.soundCloudPlaylistId: Long? get() = id.takeIf { it.startsWith(SC_PLAYLIST_PREFIX) }?.removePrefix(SC_PLAYLIST_PREFIX)?.toLongOrNull()
val Music.isSoundCloudUser: Boolean get() = id.startsWith(SC_USER_PREFIX)
val Music.soundCloudUserId: Long? get() = id.takeIf { it.startsWith(SC_USER_PREFIX) }?.removePrefix(SC_USER_PREFIX)?.toLongOrNull()
val Music.isSoundCloudLikes: Boolean get() = id == SC_LIKES_ID

object SoundCloudUris {
    const val SCHEME = "sc"
    const val HOST_TRACK = "track"

    fun trackIdOf(id: Long): String = "$SC_TRACK_PREFIX$id"
    fun playlistIdOf(id: Long): String = "$SC_PLAYLIST_PREFIX$id"
    fun userIdOf(id: Long): String = "$SC_USER_PREFIX$id"

    fun trackUri(trackId: Long): Uri = Uri.Builder().scheme(SCHEME).authority(HOST_TRACK).appendPath(trackId.toString()).build()

    fun of(track: Music): Uri? = track.soundCloudTrackId?.let(::trackUri)

    fun parseTrackId(uri: Uri?): Long? {
        if (uri == null || uri.scheme != SCHEME || uri.authority != HOST_TRACK) return null
        return uri.lastPathSegment?.toLongOrNull()
    }

    fun cacheKey(trackId: Long): String = "sc:$trackId"

    /** Validates that [raw] is an HTTPS SoundCloud URL safe to pass to `/resolve`. */
    fun isSoundCloudUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 512 || trimmed.any(Char::isWhitespace)) return false
        val parsed = trimmed.toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "https" || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        return parsed.host.lowercase() in SOUNDCLOUD_HOSTS
    }

    /** Rewrites SoundCloud artwork URLs to a crisp target size (`-t500x500.` or `-t200x200.`). */
    fun artworkUrl(rawUrl: String?, large: Boolean = true): String? {
        val raw = rawUrl?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val target = if (large) "-t500x500." else "-t200x200."
        for (size in ARTWORK_SIZES) {
            val idx = raw.indexOf(size)
            if (idx >= 0) {
                return raw.substring(0, idx) + target + raw.substring(idx + size.length)
            }
        }
        return raw
    }

    private val SOUNDCLOUD_HOSTS = setOf(
        "soundcloud.com",
        "www.soundcloud.com",
        "m.soundcloud.com",
        "on.soundcloud.com",
    )

    private val ARTWORK_SIZES = listOf(
        "-original.",
        "-t500x500.",
        "-crop.",
        "-large.",
        "-t300x300.",
        "-badge.",
        "-small.",
        "-tiny.",
    )
}
