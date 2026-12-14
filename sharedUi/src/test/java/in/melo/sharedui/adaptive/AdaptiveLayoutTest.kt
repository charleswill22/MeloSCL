/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.sharedui.adaptive

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The window classes and the grid maths every adaptive layout leans on. */
class AdaptiveLayoutTest {
    @Test
    fun widthClassesSplitAt600And840() {
        assertEquals(WidthClass.Compact, WidthClass.of(411.dp))
        assertEquals(WidthClass.Compact, WidthClass.of(599.9.dp))
        assertEquals(WidthClass.Medium, WidthClass.of(600.dp))
        assertEquals(WidthClass.Medium, WidthClass.of(777.dp))
        assertEquals(WidthClass.Expanded, WidthClass.of(840.dp))
        assertEquals(WidthClass.Expanded, WidthClass.of(1164.dp))
    }

    @Test
    fun heightClassesSplitAt480And900() {
        assertEquals(HeightClass.Compact, HeightClass.of(411.dp))
        assertEquals(HeightClass.Medium, HeightClass.of(480.dp))
        assertEquals(HeightClass.Medium, HeightClass.of(777.dp))
        assertEquals(HeightClass.Expanded, HeightClass.of(900.dp))
    }

    @Test
    fun aPhoneOnItsSideIsShortAndWideButATabletOnItsSideIsNot() {
        val phoneLandscape = windowLayoutOf(891.dp, 411.dp)
        assertTrue(phoneLandscape.isShortAndWide)
        assertTrue(phoneLandscape.isWide)

        val padLandscape = windowLayoutOf(1164.dp, 777.dp)
        assertFalse(padLandscape.isShortAndWide)
        assertTrue(padLandscape.isWide)
        assertEquals(WidthClass.Expanded, padLandscape.widthClass)

        val padPortrait = windowLayoutOf(777.dp, 1164.dp)
        assertFalse(padPortrait.isWide)
        assertEquals(WidthClass.Medium, padPortrait.widthClass)
        assertEquals(HeightClass.Expanded, padPortrait.heightClass)
    }

    @Test
    fun aSquareWindowIsNotWide() {
        assertFalse(windowLayoutOf(700.dp, 700.dp).isWide)
    }

    @Test
    fun aHalfOpenFoldIsTabletopAcrossAndBookUpright() {
        assertEquals(Posture.Flat, foldPosture(halfOpen = false, vertical = false))
        assertEquals(Posture.Tabletop, foldPosture(halfOpen = true, vertical = false))
        assertEquals(Posture.Book, foldPosture(halfOpen = true, vertical = true))
    }

    @Test
    fun onlyAFoldAcrossTheWindowMakesATabletopLayout() {
        // A Fold's inner screen on its side, half open with the fold across it.
        val across = HingeSpan(420.dp, 420.dp, vertical = false)
        assertTrue(windowLayoutOf(841.dp, 840.dp, across, Posture.Tabletop).isTabletop)
        // Upright fold, or open flat: no top and bottom halves.
        val upright = HingeSpan(420.dp, 420.dp, vertical = true)
        assertFalse(windowLayoutOf(841.dp, 840.dp, upright, Posture.Book).isTabletop)
        assertFalse(windowLayoutOf(841.dp, 840.dp, null, Posture.Flat).isTabletop)
        // The Fold's inner screen is wider than any phone: medium, not compact.
        assertEquals(WidthClass.Medium, windowLayoutOf(673.dp, 841.dp).widthClass)
    }

    @Test
    fun theSidePlayerTakesFortyPercentWithinItsLimits() {
        // The Pad on its side: 40% of 1164 dp, the pages keep 698 dp.
        assertEquals(1164.dp * 0.4f, sidePaneWidth(windowLayoutOf(1164.dp, 777.dp)))
        // A big desktop window stops at the widest pane.
        assertEquals(SidePaneMaxWidth, sidePaneWidth(windowLayoutOf(1920.dp, 1080.dp)))
        // Just expanded: the narrowest pane, as long as the pages keep their room.
        assertEquals(SidePaneMinWidth, sidePaneWidth(windowLayoutOf(840.dp, 700.dp)))
    }

    @Test
    fun noSidePlayerOnPhonesPortraitTabletsOrShortWindows() {
        assertNull(sidePaneWidth(windowLayoutOf(411.dp, 891.dp)))
        assertNull(sidePaneWidth(windowLayoutOf(777.dp, 1164.dp)))
        // A phone on its side is wide enough but far too short.
        assertNull(sidePaneWidth(windowLayoutOf(891.dp, 411.dp)))
    }

    @Test
    fun columnsKeepAPhoneAtItsCountAndAddCellsOnWideWindows() {
        // Library suggestions: three on a phone, more on a tablet, never past eight.
        assertEquals(3, columns(379.dp, 104.dp, 12.dp, atLeast = 3, atMost = 8))
        assertEquals(6, columns(745.dp, 104.dp, 12.dp, atLeast = 3, atMost = 8))
        assertEquals(8, columns(1920.dp, 104.dp, 12.dp, atLeast = 3, atMost = 8))
        // Home pills: two on a phone, four across the Pad in portrait.
        assertEquals(2, columns(379.dp, 170.dp, 8.dp, atLeast = 2))
        assertEquals(4, columns(745.dp, 170.dp, 8.dp, atLeast = 2))
    }

    @Test
    fun columnsCountACellThatFitsExactly() {
        // Three 100dp cells and two 10dp gaps fill 320dp exactly.
        assertEquals(3, columns(320.dp, 100.dp, 10.dp))
        assertEquals(2, columns(319.dp, 100.dp, 10.dp))
    }

    @Test
    fun columnsNeverGoBelowAtLeastEvenWhenAtMostIsSmaller() {
        assertEquals(1, columns(10.dp, 100.dp, 10.dp))
        assertEquals(3, columns(10.dp, 100.dp, 10.dp, atLeast = 3, atMost = 2))
    }

    @Test
    fun shelfPagesAreOneOnAPhoneAndSideBySideOnATablet() {
        // A phone: one page, the next peeking in.
        assertEquals(355.dp, shelfPageWidth(379.dp, gap = 12.dp, peek = 24.dp))
        // The Pad in portrait: two pages side by side.
        val pad = shelfPageWidth(745.dp, gap = 12.dp, peek = 24.dp)
        assertEquals((745.dp - 24.dp - 12.dp) / 2, pad)
        assertTrue(pad >= ShelfPageMinWidth)
        // Never narrower than a row can hold.
        assertEquals(160.dp, shelfPageWidth(100.dp, gap = 12.dp, peek = 24.dp))
    }
}
