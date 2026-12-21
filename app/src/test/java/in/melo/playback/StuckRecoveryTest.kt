/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.playback

import androidx.media3.common.PlaybackException
import androidx.media3.common.util.StuckPlayerException
import androidx.media3.exoplayer.ExoPlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A player that stops advancing is brought back instead of being left stopped. */
class StuckRecoveryTest {
    private fun stuck(type: Int): PlaybackException =
        ExoPlaybackException.createForUnexpected(StuckPlayerException(type, 10_000), PlaybackException.ERROR_CODE_TIMEOUT)

    @Test fun aStalledTrackIsOpenedAgainWhereItStopped() {
        assertEquals(StuckRecovery.Reopen, stuckRecovery(stuck(StuckPlayerException.STUCK_PLAYING_NO_PROGRESS), reopened = 0))
        assertEquals(StuckRecovery.Reopen, stuckRecovery(stuck(StuckPlayerException.STUCK_BUFFERING_NO_PROGRESS), reopened = 2))
    }

    @Test fun aTrackThatKeepsStallingGivesWayToTheNextOne() {
        assertEquals(StuckRecovery.Next, stuckRecovery(stuck(StuckPlayerException.STUCK_PLAYING_NO_PROGRESS), MAX_STUCK_REOPENS))
    }

    @Test fun aTrackPlayingPastItsEndMovesOn() {
        assertEquals(StuckRecovery.Next, stuckRecovery(stuck(StuckPlayerException.STUCK_PLAYING_NOT_ENDING), reopened = 0))
    }

    @Test fun otherErrorsAndAPlayerHeldBackOnPurposeAreLeftToTheUsualRecovery() {
        assertNull(stuckRecovery(stuck(StuckPlayerException.STUCK_SUPPRESSED), reopened = 0))
        assertNull(stuckRecovery(PlaybackException("dropped", null, PlaybackException.ERROR_CODE_TIMEOUT), reopened = 0))
    }

    @Test fun aMissingLocalFileIsSkippedButAMissingNetworkTrackIsNot() {
        val gone = PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
        assertEquals(true, isMissingLocalFile(gone, "content"))
        assertEquals(true, isMissingLocalFile(gone, "file"))
        assertEquals(false, isMissingLocalFile(gone, "https"))
        assertEquals(false, isMissingLocalFile(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, "content"))
    }
}
