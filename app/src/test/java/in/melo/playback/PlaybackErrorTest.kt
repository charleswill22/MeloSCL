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
import `in`.melo.R
import org.junit.Assert.assertEquals
import org.junit.Test

/** Playback failures read from string resources, so they show in the app's language. */
class PlaybackErrorTest {
    @Test fun aNetworkDropReadsAsAConnectionProblem() {
        assertEquals(R.string.playback_error_connection, playbackErrorRes(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertEquals(R.string.playback_error_connection, playbackErrorRes(PlaybackException.ERROR_CODE_TIMEOUT))
    }

    @Test fun aDecoderFailureAndAnUnknownFailureHaveTheirOwnMessages() {
        assertEquals(R.string.playback_error_decoding, playbackErrorRes(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertEquals(R.string.playback_error_generic, playbackErrorRes(PlaybackException.ERROR_CODE_UNSPECIFIED))
    }
}
