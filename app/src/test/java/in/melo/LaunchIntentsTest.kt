/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchIntentsTest {
    @Test fun aLinkIsOpenedOnTheFirstStart() {
        assertTrue(LaunchIntents.isFresh(firstStart = true, flags = Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @Test fun aRecreatedScreenDoesNotOpenTheOldLinkAgain() {
        // Rotation, a system dark-mode switch or a language change recreate the activity with its old intent.
        assertFalse(LaunchIntents.isFresh(firstStart = false, flags = 0))
    }

    @Test fun reopeningFromRecentsDoesNotOpenTheOldLinkAgain() {
        assertFalse(LaunchIntents.isFresh(firstStart = true, flags = Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
    }
}
