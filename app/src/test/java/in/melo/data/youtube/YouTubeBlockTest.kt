/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.youtube

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.IOException

class YouTubeBlockTest {
    @Test fun theBotCheckIsFoundUnderThePlayersWrapping() {
        val wrapped = IOException("outer", IOException("Stream resolution failed", SignInConfirmNotBotException("bot")))
        assertTrue(YouTubeBlock.isBotCheck(wrapped))
    }

    @Test fun otherFailuresAreNotTheBotCheck() {
        assertFalse(YouTubeBlock.isBotCheck(IOException("timeout")))
        assertFalse(YouTubeBlock.isBotCheck(null))
    }
}
