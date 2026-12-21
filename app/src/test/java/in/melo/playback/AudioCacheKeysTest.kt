/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.playback

import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Test

/** A track streamed at Low or Normal is cached under a capped name; the cache list must find it. */
@UnstableApi
class AudioCacheKeysTest {
    @Test
    fun cappedCopiesOfATrackAreFound() {
        val id = "ytm:track:abc123"
        val low = YouTubeUris.cacheKey(id, 72_000L)
        val normal = YouTubeUris.cacheKey(id, 136_000L)
        val full = YouTubeUris.cacheKey(id)
        val other = YouTubeUris.cacheKey("ytm:track:abc1234", 72_000L)
        val keys = listOf(low, normal, full, other)
        assertEquals(setOf(low, normal), AudioCache.cappedKeys(keys, id).toSet())
    }

    @Test
    fun aSpotifyMatchHasItsCappedCopyFound() {
        val id = "spotify:track:4uLU6hMCjMI75M1A2tKUQC"
        val capped = YouTubeUris.cacheKey(id, 136_000L)
        assertEquals(listOf(capped), AudioCache.cappedKeys(listOf(capped, YouTubeUris.cacheKey(id)), id))
    }

    @Test
    fun aLocalTrackHasNoCappedCopies() {
        assertEquals(emptyList<String>(), AudioCache.cappedKeys(listOf("audio:yt-x-72k"), "content://media/external/audio/1"))
    }
}
