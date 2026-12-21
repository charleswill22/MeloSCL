/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.utils

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class LrcParsingTest {
    @Test fun aLineSungMoreThanOnceKeepsEveryStamp() {
        val lines = checkNotNull(LyricsUtils.parseLyrics("[00:10.00][01:20.50]Chorus\n[00:15.00]Verse").synced)
        assertEquals(listOf(10_000, 15_000, 80_500), lines.map { it.time })
        assertEquals(listOf("Chorus", "Verse", "Chorus"), lines.map { it.line })
    }

    @Test fun shortMinutesMissingAndShortFractionsAreRead() {
        val lines = checkNotNull(LyricsUtils.parseLyrics("[0:05]One\n[1:02.5]Two\n[100:00.123]Three").synced)
        assertEquals(listOf(5_000, 62_500, 6_000_123), lines.map { it.time })
    }

    @Test fun millisPadsFractionsLikeDecimals() {
        assertEquals(1_500L, LyricsUtils.lrcMillis("0", "1", "5"))
        assertEquals(1_050L, LyricsUtils.lrcMillis("0", "1", "05"))
        assertEquals(1_005L, LyricsUtils.lrcMillis("0", "1", "005"))
        assertEquals(61_000L, LyricsUtils.lrcMillis("1", "1", null))
    }

    @Test fun writtenLrcUsesPlainDigitsInEveryLanguage() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
            val lines = checkNotNull(LyricsUtils.parseLyrics("[01:02.34]Hello").synced)
            val lrc = LyricsUtils.syncedToLrcString(lines)
            assertEquals("[01:02.34]Hello", lrc.trim())
            assertEquals(62_340, checkNotNull(LyricsUtils.parseLyrics(lrc).synced).single().time)
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun theOffsetHeaderMovesEveryLineAndWord() {
        val lines = checkNotNull(LyricsUtils.parseLyrics("[offset:+500]\n[00:10.00]<00:10.00>One <00:10.80>two\n[00:00.20]Start").synced)
        assertEquals(listOf(0, 9_500), lines.map { it.time })
        assertEquals(listOf(9_500, 10_300), checkNotNull(lines[1].words).map { it.time })
        val later = checkNotNull(LyricsUtils.parseLyrics("[offset:-250]\n[00:01.00]Late").synced)
        assertEquals(1_250, later.single().time)
    }
}
