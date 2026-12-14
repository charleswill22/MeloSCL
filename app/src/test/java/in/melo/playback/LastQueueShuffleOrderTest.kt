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
import org.junit.Test

class LastQueueShuffleOrderTest {
    @Test fun theListOrderSurvivesBeingWrittenDown() {
        val order = listOf(
            Music("spotify:track:1", "One", "Artist A", MusicKind.Track, durationMs = 180_000, album = "Album"),
            Music("spotify:track:2", "Two", "Artist B", MusicKind.Track, imageUrl = "https://example.com/2.jpg"),
            Music("content://media/3", "Three", "Artist C", MusicKind.Track, mediaUri = "content://media/3", quality = "FLAC"),
        )
        assertEquals(order, LastQueue.decodeTracks(LastQueue.encodeTracks(order)))
    }
}
