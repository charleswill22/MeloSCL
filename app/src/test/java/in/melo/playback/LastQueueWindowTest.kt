/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.playback

import `in`.melo.data.Music
import `in`.melo.data.MusicKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LastQueueWindowTest {
    @Test fun aLongPlaylistKeepsFarMoreThanAHundredTracksAhead() {
        // Track 50 of a 300-track playlist: the whole rest of the list comes back after a restart.
        val kept = LastQueue.keptRange(size = 300, current = 49)
        assertEquals(0, kept.first)
        assertEquals(299, kept.last)
    }

    @Test fun theKeptPartStaysWithinTheLimits() {
        val kept = LastQueue.keptRange(size = 5_000, current = 2_000)
        assertEquals(2_000 - LastQueue.KEEP_BEHIND, kept.first)
        assertEquals(2_000 + LastQueue.KEEP_AHEAD, kept.last)
        assertTrue(LastQueue.KEEP_AHEAD >= 500)
    }

    @Test fun autoplaySongsAreMarkedWhenWrittenDown() {
        val entries = listOf(
            LastQueue.Entry(Music("a", "A", "X", MusicKind.Track), queued = false),
            LastQueue.Entry(Music("b", "B", "Y", MusicKind.Track), queued = true),
            LastQueue.Entry(Music("c", "C", "Z", MusicKind.Track), queued = false, radio = true),
        )
        assertEquals(entries, LastQueue.decodeEntries(LastQueue.encodeEntries(entries)))
    }
}
