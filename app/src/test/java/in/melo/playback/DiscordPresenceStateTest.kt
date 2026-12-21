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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the card is up: the listener's intent, not the decoder's moment-to-moment state. */
class DiscordPresenceStateTest {
    private val none = Player.PLAYBACK_SUPPRESSION_REASON_NONE

    @Test fun playingShowsTheCard() {
        assertTrue(presenceShouldShow(true, Player.STATE_READY, none))
    }

    @Test fun bufferingKeepsTheCard() {
        // The gap at every streamed track change and seek: clearing here made the card flicker.
        assertTrue(presenceShouldShow(true, Player.STATE_BUFFERING, none))
    }

    @Test fun pausingTakesTheCardDown() {
        assertFalse(presenceShouldShow(false, Player.STATE_READY, none))
        assertFalse(presenceShouldShow(false, Player.STATE_BUFFERING, none))
    }

    @Test fun anInterruptionTakesTheCardDown() {
        assertFalse(presenceShouldShow(true, Player.STATE_READY, Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS))
    }

    @Test fun anEndedOrFailedPlayerShowsNothing() {
        assertFalse(presenceShouldShow(true, Player.STATE_ENDED, none))
        assertFalse(presenceShouldShow(true, Player.STATE_IDLE, none))
    }
}
