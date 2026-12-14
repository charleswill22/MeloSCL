/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.playback

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueOpsTest {
    @Test fun anIndexPastTheEndOfAShorterQueueIsRefused() {
        // The queue sheet asked to remove item 5 after the queue shrank to 3.
        assertFalse(QueueOps.validIndex(5, 3))
        assertFalse(QueueOps.validIndex(3, 3))
        assertFalse(QueueOps.validIndex(-1, 3))
        assertTrue(QueueOps.validIndex(2, 3))
    }

    @Test fun aMoveNeedsBothEndsInTheQueue() {
        assertTrue(QueueOps.validMove(0, 2, 3))
        assertFalse(QueueOps.validMove(0, 3, 3))
        assertFalse(QueueOps.validMove(4, 1, 3))
    }

    @Test fun repeatAllStartsTheListOverInsteadOfAutoplay() {
        assertFalse(QueueOps.autoplayMayExtend(autoplayOn = true, repeatMode = Player.REPEAT_MODE_ALL))
        assertTrue(QueueOps.autoplayMayExtend(autoplayOn = true, repeatMode = Player.REPEAT_MODE_OFF))
        assertTrue(QueueOps.autoplayMayExtend(autoplayOn = true, repeatMode = Player.REPEAT_MODE_ONE))
        assertFalse(QueueOps.autoplayMayExtend(autoplayOn = false, repeatMode = Player.REPEAT_MODE_OFF))
    }

    private fun unshuffle(original: String, items: String, current: Int) =
        QueueOps.unshuffle(original.map(Char::toString), items.map(Char::toString), current) { it }
            ?.let { (earlier, later) -> earlier.joinToString("") to later.joinToString("") }

    @Test fun shuffleOffPutsTheListBackAroundTheTrackPlaying() {
        assertEquals("AB" to "DE", unshuffle(original = "ABCDE", items = "ECADB", current = 1))
    }

    @Test fun aRadioTrackPlayingKeepsPlayingAndTheListComesBackInOrder() {
        // Radio track X was added after shuffle and plays now; C played just before it.
        assertEquals("ABC" to "DEY", unshuffle(original = "ABCDE", items = "EACXDBY", current = 3))
    }

    @Test fun aRemovedTrackDoesNotComeBack() {
        assertEquals("A" to "", unshuffle(original = "ABC", items = "CA", current = 0))
    }

    @Test fun aTrackPlayingWithNoListTrackBeforeItGoesFirst() {
        assertEquals("" to "ABC", unshuffle(original = "ABC", items = "XCBA", current = 0))
    }

    @Test fun nothingPlayingGivesNothingBack() {
        assertNull(unshuffle(original = "ABC", items = "", current = 0))
    }

    @Test fun theTouchedCopyOfADuplicateIsTheOneRemoved() {
        // B was added with Play next twice; the second copy, at row 3, was swiped away.
        val ids = listOf("A", "B", "B", "C")
        assertEquals(2, QueueOps.removalIndex(ids, "B", shownAt = 2, current = 0))
    }

    @Test fun anOutdatedRowFallsBackToTheFirstCopyThatIsNotPlaying() {
        val ids = listOf("B", "A", "B")
        assertEquals(2, QueueOps.removalIndex(ids, "B", shownAt = 1, current = 0))
        assertNull(QueueOps.removalIndex(ids, "Z", shownAt = null, current = 0))
    }

    @Test fun theTrackPlayingIsNeverRemoved() {
        assertNull(QueueOps.removalIndex(listOf("A"), "A", shownAt = 0, current = 0))
    }

    @Test fun thePositionIsReadOnlyWhileItCanMove() {
        assertTrue(PositionTicks.needed(isPlaying = true, playWhenReady = true, playbackState = Player.STATE_READY))
        assertTrue(PositionTicks.needed(isPlaying = false, playWhenReady = true, playbackState = Player.STATE_BUFFERING))
        assertFalse(PositionTicks.needed(isPlaying = false, playWhenReady = false, playbackState = Player.STATE_READY))
        assertFalse(PositionTicks.needed(isPlaying = false, playWhenReady = true, playbackState = Player.STATE_ENDED))
    }
}
