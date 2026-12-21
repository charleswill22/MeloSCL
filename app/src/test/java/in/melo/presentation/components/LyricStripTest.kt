/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.presentation.components

import `in`.melo.data.model.SyncedLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The strip's lookups into one song's lines, and that a leaving line never reads another song's. */
class LyricStripTest {
    // Intro, two sung lines, a two-stamp break, a sung line, an untimed tail break.
    private val song = StripSong(
        listOf(
            SyncedLine(0, ""),
            SyncedLine(5_000, "one"),
            SyncedLine(8_000, "two"),
            SyncedLine(11_000, ""),
            SyncedLine(13_000, ""),
            SyncedLine(20_000, "three"),
            SyncedLine(24_000, ""),
        ),
    )

    @Test
    fun introCountsDownToTheFirstSungLine() {
        assertTrue(song.isIntro(0))
        assertTrue(song.isIntro(-1))
        assertEquals(0L to 5_000L, song.breakSpan(0, song.lines[0]))
    }

    @Test
    fun aBreakOfSeveralStampsIsOneBarFromItsFirstStamp() {
        assertEquals(3, song.breakStart(4))
        assertEquals(11_000L to 20_000L, song.breakSpan(4, song.lines[4]))
        assertEquals(StripLine(song, 3, song.lines[3], "").isBreakBar, StripLine(song, 4, song.lines[4], "").isBreakBar)
    }

    @Test
    fun aBreakWithNothingSungAfterHasNoBar() {
        assertNull(song.breakSpan(6, song.lines[6]))
        assertNull(song.breakSpan(1, song.lines[1]))
    }

    @Test
    fun aLineFromALongerSongIsLookedUpSafely() {
        // A line still leaving after a skip can sit past the end of a shorter song's lines.
        val longer = StripSong(List(50) { SyncedLine(it * 1_000, if (it % 10 == 9) "" else "line $it") })
        val leaving = StripLine(longer, 49, longer.lines[49], "")
        val arriving = StripLine(song, 1, song.lines[1], "one")
        assertTrue(leaving.isBreakBar)
        assertFalse(arriving.isBreakBar)
        assertEquals(49, longer.breakStart(49))
        assertTrue(song.breakStart(49) in 0..song.lines.size)
        assertNull(song.breakSpan(49, longer.lines[49]))
        assertNotEquals(leaving, StripLine(song, 49, longer.lines[49], ""))
    }

    @Test
    fun anIndexJustPastTheEndOrBeforeTheStartIsLookedUpSafely() {
        // The reported crash: a line index equal to the number of lines.
        val gap = SyncedLine(30_000, "")
        val end = song.lines.size
        assertEquals(end - 1, song.breakStart(end))
        assertNull(song.breakSpan(end, gap))
        assertNull(song.breakSpan(end + 1, gap))
        assertEquals(0, song.breakStart(-1))
        assertEquals(0L to 5_000L, song.breakSpan(-1, null))
    }
}
