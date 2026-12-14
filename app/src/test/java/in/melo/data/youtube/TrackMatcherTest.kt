/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.youtube

import `in`.melo.data.Music
import `in`.melo.data.MusicKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Matching rules only: no network, no stored matches. */
class TrackMatcherTest {
    private fun track(title: String, artist: String, durationMs: Int = 200_000, album: String = "") =
        Music("ytm:track:x", title, artist, MusicKind.Track, durationMs = durationMs, album = album)

    @Test fun titleComparisonIgnoresRemasterAndFeaturing() {
        assertEquals(1.0, TrackMatcher.titleSimilarity("Song - Remastered 2011", "Song"), 0.001)
        assertEquals(1.0, TrackMatcher.titleSimilarity("Song (feat. Guest)", "Song"), 0.001)
    }

    @Test fun artistComparisonReadsABulletSeparatedCredit() {
        val score = TrackMatcher.artistSimilarity("Artist • Other", "Artist", "Song")
        assertTrue(score >= 0.99)
    }

    @Test fun featuredCreditDoesNotHideThePrimaryArtist() {
        val score = TrackMatcher.artistSimilarity("Artist feat. Guest", "Artist", "Song")
        assertTrue(score >= 0.99)
    }

    @Test fun bestMatchPrefersTheOriginalOverALiveVersion() {
        val query = MatchQuery("k", "Song", "Artist", 200_000, "Album")
        val live = track("Song - Live", "Artist")
        val studio = track("Song", "Artist")
        val chosen = TrackMatcher.bestMatch(query, listOf(live, studio), emptyList())
        assertEquals(studio, chosen?.first)
    }

    @Test fun bestMatchKeepsARecordingWhoseCreditAddsAFeaturedArtist() {
        val query = MatchQuery("k", "Song", "Artist feat. Guest", 200_000)
        val candidate = track("Song", "Artist")
        val score = TrackMatcher.bestMatch(query, listOf(candidate), emptyList())?.second ?: 0.0
        assertTrue(score >= 0.55)
    }

    @Test fun anotherArtistsSongWithTheSameTitleAndLengthIsNoMatch() {
        val query = MatchQuery("k", "MISS ME ?", "EMP1RE", 179_000)
        val sameLength = track("Miss Me", "Mike d'Abo", durationMs = 179_000)
        assertNull(TrackMatcher.bestMatch(query, listOf(sameLength), listOf(sameLength)))
        val rewind = MatchQuery("k", "REWIND", "EMP1RE", 207_000)
        assertNull(TrackMatcher.bestMatch(rewind, listOf(track("Rewind", "Someone Else", durationMs = 198_000)), emptyList()))
    }

    @Test fun theSameAlbumConfirmsARecordingWithAnUnexpectedCredit() {
        val query = MatchQuery("k", "Song", "Studio Band", 200_000, "The Album")
        val candidate = track("Song", "Lead Singer", album = "The Album")
        assertTrue((TrackMatcher.bestMatch(query, listOf(candidate), emptyList())?.second ?: 0.0) >= 0.55)
    }

    @Test fun anArtistNameInAnotherScriptIsKeptWhenTheLengthMatches() {
        val query = MatchQuery("k", "Song", "Jay Chou", 200_000)
        val translated = track("Song", "周杰倫", durationMs = 201_000)
        assertTrue((TrackMatcher.bestMatch(query, listOf(translated), emptyList())?.second ?: 0.0) >= 0.55)
        assertNull(TrackMatcher.bestMatch(query, listOf(track("Song", "周杰倫", durationMs = 220_000)), emptyList()))
    }
}
