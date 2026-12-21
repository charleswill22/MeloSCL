/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.discord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Contracts only: what the card is built from, with no socket and no Discord. */
class DiscordCardTest {
    private val track = DiscordTrack("Song", "Artist", "Album", "https://i.ytimg.com/vi/x/hq.jpg", "dQw4w9WgXcQ")

    @Test fun timestampsComeFromTheSampleNotTheSend() {
        val (start, end) = DiscordRPC.timestamps(positionMs = 60_000, durationMs = 200_000, speed = 1f, sampledAtMs = 1_000_000)
        assertEquals(940_000L, start)
        assertEquals(1_140_000L, end)
    }

    @Test fun speedDividesBothSides() {
        val (start, end) = DiscordRPC.timestamps(positionMs = 60_000, durationMs = 180_000, speed = 2f, sampledAtMs = 1_000_000)
        assertEquals(970_000L, start)
        assertEquals(1_060_000L, end)
    }

    @Test fun anUnknownDurationHasNoEnd() {
        assertNull(DiscordRPC.timestamps(5_000, 0, 1f, 1_000_000).second)
    }

    @Test fun aNonsenseSpeedIsTreatedAsNormal() {
        assertEquals(DiscordRPC.timestamps(5_000, 10_000, 1f, 100_000), DiscordRPC.timestamps(5_000, 10_000, 0f, 100_000))
        assertEquals(DiscordRPC.timestamps(5_000, 10_000, 1f, 100_000), DiscordRPC.timestamps(5_000, 10_000, Float.NaN, 100_000))
    }

    @Test fun aPositionPastTheEndEndsNow() {
        val (_, end) = DiscordRPC.timestamps(250_000, 200_000, 1f, 1_000_000)
        assertEquals(1_000_000L, end)
    }

    @Test fun placeholdersAreReplacedInOnePass() {
        val tricky = track.copy(title = "{artist_name} Remix")
        assertEquals("{artist_name} Remix by Artist", DiscordRPC.resolveVariables("{song_name} by {artist_name}", tricky))
    }

    @Test fun onlyAPlausibleVideoIdMakesAWatchLink() {
        assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", DiscordRPC.watchUrl(track))
        assertNull(DiscordRPC.watchUrl(track.copy(videoId = "x&list=evil")))
        assertNull(DiscordRPC.watchUrl(track.copy(videoId = null)))
    }

    @Test fun publicArtworkGoesThrough() {
        for (url in listOf(
            "https://i.ytimg.com/vi/abc/maxresdefault.jpg",
            "https://lh3.googleusercontent.com/abc=w544-h544",
            "https://i.scdn.co/image/ab67616d0000b273",
        )) assertEquals(url, DiscordRPC.publicArtworkUrl(url))
    }

    @Test fun privateOrLocalArtworkStaysOnThePhone() {
        for (url in listOf(
            "content://in.melo.art/art?src=x",
            "file:///storage/emulated/0/Music/cover.jpg",
            "http://192.168.1.20:8096/Items/1/Images/Primary",
            "http://10.0.0.2/cover.jpg",
            "https://[fe80::1]/cover.jpg",
            "http://localhost:4533/rest/getCoverArt",
            "https://nas.local/cover.jpg",
            "https://jellyfin/cover.jpg",
            "https://music.example.com/cover.jpg?api_key=secret",
            "https://music.example.com/rest/getCoverArt?id=1&t=x&token=abc",
            "https://user:pass@music.example.com/cover.jpg",
            null,
        )) assertNull(url, DiscordRPC.publicArtworkUrl(url))
    }

    @Test fun theSameCardIsRecognisedDespiteANewSample() {
        val first = PresenceCard(track, 60_000, 200_000, 1f, 1_000_000, CardStyle(), null)
        // Read 5 s later, 5 s further in: the same bar.
        val later = first.copy(positionMs = 65_000, sampledAtMs = 1_005_000)
        assertTrue(later.sameAs(first))
        // Read 5 s later at the same position: playback stalled, so the bar moved.
        assertFalse(first.copy(sampledAtMs = 1_005_000).sameAs(first))
        assertFalse(first.copy(track = track.copy(title = "Next")).sameAs(first))
        assertFalse(first.copy(style = CardStyle(status = "dnd")).sameAs(first))
        assertFalse(first.copy(audioQuality = "Lossless").sameAs(first))
        assertFalse(first.copy(durationMs = 0).sameAs(first))
        assertFalse(first.sameAs(null))
    }
}
