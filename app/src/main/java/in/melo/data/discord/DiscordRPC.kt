/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.discord

import android.content.Context
import `in`.melo.R
import com.my.kizzy.rpc.KizzyRPC
import com.my.kizzy.rpc.RpcImage
import kotlinx.coroutines.CancellationException
import java.util.Locale

/** What the presence card needs to know about the playing track. */
data class DiscordTrack(
    val title: String,
    val artist: String,
    val album: String,
    /** Cover art; Discord can only show an http(s) URL. */
    val artworkUrl: String?,
    /** The YouTube Music video the track plays from, when known. */
    val videoId: String?,
)

/**
 * Publishes what's playing to Discord as a Rich Presence activity.
 *
 * Discord has no API for a third-party app to set a user's presence, so this signs
 * in with the account's own token over the gateway its Android client uses (see
 * [SuperProperties]). The settings page warns about this before asking for a login.
 *
 * ```
 *   Listening to Melo              <- activityName, or the app's name
 *   +----+  Song title             <- details
 *   |art |  Artist                 <- state
 *   +----+  Hi-Res Lossless · FLAC · 24-bit · 96 kHz
 *           ------ 1:04 / 3:47     <- from the timestamps
 *   [ Listen on YouTube Music ]    <- button 1
 *   [ Visit Melo              ]    <- button 2
 * ```
 */
class DiscordRPC(
    val context: Context,
    token: String,
) : KizzyRPC(
    token = token,
    os = "Android",
    browser = "Discord Android",
    device = android.os.Build.DEVICE,
    userAgent = SuperProperties.userAgent,
    superPropertiesBase64 = SuperProperties.superPropertiesBase64,
) {
    /**
     * Pushes [track] as the current activity.
     *
     * The position becomes a start/end timestamp pair, which Discord counts down
     * on its own clock, so a presence only needs re-sending when something changes.
     * [sampledAtMillis] is the wall-clock time [currentPlaybackTimeMillis] was read
     * at: the push can wait seconds for artwork or a session, and timing it from
     * the moment it is sent put the bar behind by that wait.
     */
    suspend fun updateSong(
        track: DiscordTrack,
        currentPlaybackTimeMillis: Long,
        durationMillis: Long,
        playbackSpeed: Float = 1.0f,
        useDetails: Boolean = false,
        status: String = "online",
        button1Text: String = "",
        button1Visible: Boolean = true,
        button2Text: String = "",
        button2Visible: Boolean = true,
        activityType: String = "listening",
        activityName: String = "",
        audioQuality: String? = null,
        sampledAtMillis: Long = System.currentTimeMillis(),
    ): Result<Unit> = try {
        val speed = playbackSpeed.takeIf { it.isFinite() && it > 0f } ?: 1.0f
        val times = timestamps(currentPlaybackTimeMillis, durationMillis, speed, sampledAtMillis)

        val titleWithRate = if (speed != 1.0f) {
            "${track.title} [${String.format(Locale.ROOT, "%.2fx", speed)}]"
        } else {
            track.title
        }

        val watch = watchUrl(track)
        val buttonsList = mutableListOf<Pair<String, String>>()
        // A device file has no page to open.
        if (button1Visible && watch != null) {
            buttonsList.add(resolveVariables(button1Text.ifEmpty { DEFAULT_BUTTON_1 }, track) to watch)
        }
        if (button2Visible) {
            buttonsList.add(resolveVariables(button2Text.ifEmpty { DEFAULT_BUTTON_2 }, track) to PROJECT_URL)
        }

        val type = when (activityType) {
            "playing" -> Type.PLAYING
            "watching" -> Type.WATCHING
            "competing" -> Type.COMPETING
            else -> Type.LISTENING
        }

        setActivity(
            // Discord's status line is the activity's name, so leading with the song puts it there:
            // "Melo · Song" in the member list and over the card, as the details line stays the title.
            name = activityName.ifEmpty { appName() }.let { if (useDetails) "$it · ${track.title}" else it },
            details = titleWithRate,
            state = track.artist,
            detailsUrl = watch,
            // Only a public web picture: a device file's artwork, or one served by a
            // private server, sends none and Discord draws the application's icon.
            largeImage = publicArtworkUrl(track.artworkUrl)?.takeIf { DiscordApplication.ID.isNotBlank() }
                ?.let { RpcImage.ExternalImage(it) },
            smallImage = null,
            // The card's third line, absent for ordinary lossy streams.
            largeText = audioQuality,
            smallText = null,
            buttons = buttonsList.ifEmpty { null },
            type = type,
            statusDisplayType = if (useDetails) StatusDisplayType.NAME else StatusDisplayType.STATE,
            since = sampledAtMillis,
            startTime = times.first,
            endTime = times.second,
            // An empty id would be sent as is and refused, so none until one exists.
            applicationId = DiscordApplication.ID.ifBlank { null },
            status = status,
        )
        Result.success(Unit)
    } catch (cancellation: CancellationException) {
        // A push the player has already replaced: stop here, don't report it as a failure.
        throw cancellation
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun appName(): String = context.getString(R.string.app_name).removeSuffix(" Dev")

    companion object {
        const val PROJECT_URL = "https://github.com/aarush-io/melo"
        const val DEFAULT_BUTTON_1 = "Listen on YouTube Music"
        const val DEFAULT_BUTTON_2 = "Visit Melo"

        fun watchUrl(track: DiscordTrack): String? =
            track.videoId?.takeIf { VIDEO_ID.matches(it) }?.let { "https://music.youtube.com/watch?v=$it" }

        private val VIDEO_ID = Regex("[A-Za-z0-9_-]{6,20}")
        private val PLACEHOLDER = Regex("\\{(song_name|artist_name|album_name)\\}")

        /**
         * Replaces {song_name}, {artist_name} and {album_name} in one pass, so a
         * title that itself contains "{artist_name}" stays as written.
         */
        fun resolveVariables(text: String, track: DiscordTrack): String = PLACEHOLDER.replace(text) {
            when (it.groupValues[1]) {
                "song_name" -> track.title
                "artist_name" -> track.artist
                else -> track.album
            }
        }

        /**
         * The card's start and end, in wall-clock milliseconds, for a track at
         * [positionMs] of [durationMs] read at [sampledAtMs]. Speed divides both
         * out: at 1.5x the wall-clock time left is not the media time left. With
         * no known duration there is no end, which Discord shows as time elapsed;
         * an end of "now" showed a song that had already finished.
         */
        fun timestamps(positionMs: Long, durationMs: Long, speed: Float, sampledAtMs: Long): Pair<Long, Long?> {
            val rate = speed.takeIf { it.isFinite() && it > 0f } ?: 1.0f
            val position = positionMs.coerceAtLeast(0L)
            val start = sampledAtMs - (position / rate).toLong()
            val end = if (durationMs > 0L) {
                sampledAtMs + ((durationMs - position).coerceAtLeast(0L) / rate).toLong()
            } else {
                null
            }
            return start to end
        }

        private val PRIVATE_SUFFIXES = listOf(".local", ".lan", ".home", ".internal", ".home.arpa", ".localdomain", ".corp")
        private val SECRET_QUERY = Regex(
            "(^|[?&])(api[_-]?key|apikey|key|token|access[_-]?token|auth|authorization|password|passwd|pwd|secret|sig|signature|x-plex-token|x-emby-token|session|sid)=",
            RegexOption.IGNORE_CASE,
        )

        /**
         * [url] when it is a picture Discord may fetch and show to the user's friends.
         *
         * The mirrored asset's key carries the original URL, so whatever is sent
         * is readable by anyone who can see the profile. An add-on or self-hosted
         * server's cover (a LAN address, localhost, a .local name, a URL with an
         * API key or token in it) stays on the phone, as does anything that is not
         * a web URL — a device file's `content://` or `file://` artwork.
         */
        fun publicArtworkUrl(url: String?): String? {
            val value = url?.trim()?.takeIf { it.length <= 1024 } ?: return null
            val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase()
            if (scheme != "https" && scheme != "http") return null
            if (uri.rawUserInfo != null) return null
            val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
            if (!host.contains('.') || host == "localhost" || host.endsWith(".localhost")) return null
            if (PRIVATE_SUFFIXES.any { host.endsWith(it) }) return null
            if (isIpLiteral(host)) return null
            if (uri.rawQuery?.let { SECRET_QUERY.containsMatchIn(it) } == true) return null
            return value
        }

        private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

        /** An IP address of any kind: a public one is as revealing as a private one. */
        private fun isIpLiteral(host: String): Boolean =
            host.startsWith("[") || host.contains(':') || IPV4.matches(host)
    }
}
