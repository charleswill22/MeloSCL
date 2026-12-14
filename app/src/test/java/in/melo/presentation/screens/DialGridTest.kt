/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.presentation.screens

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** How a Speed Dial page lays its tiles out on a tablet: the biggest tiles that all fit. */
class DialGridTest {
    @Test
    fun nineTilesStayThreeByThreeBesideTheSidePlayer() {
        // The pages beside the side player on the Pad: 666 dp of content, about 520 dp of room.
        assertEquals(3 to 3, dialGrid(9, 666.dp, 520.dp, 8.dp))
    }

    @Test
    fun twelveTilesTakeFourColumnsWhenFourRowsWouldNotFit() {
        assertEquals(3 to 4, dialGrid(12, 666.dp, 520.dp, 8.dp))
    }

    @Test
    fun aTallNarrowRoomKeepsThePhoneShape() {
        assertEquals(4 to 3, dialGrid(12, 380.dp, 700.dp, 8.dp))
        assertEquals(3 to 3, dialGrid(9, 380.dp, 700.dp, 8.dp))
    }

    @Test
    fun aShortWideRoomLaysTheTilesInFewerRows() {
        assertEquals(2 to 6, dialGrid(12, 1100.dp, 300.dp, 8.dp))
    }
}
