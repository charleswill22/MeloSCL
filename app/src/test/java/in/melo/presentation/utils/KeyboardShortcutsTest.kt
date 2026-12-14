/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.presentation.utils

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which keys on a hardware keyboard drive playback, and which are left alone. */
class KeyboardShortcutsTest {
    private fun shortcut(key: Int, ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false, meta: Boolean = false) =
        playbackShortcut(key, ctrl, alt, shift, meta)

    @Test
    fun spacePlaysAndArrowsSeek() {
        assertEquals(PlaybackShortcut.PlayPause, shortcut(KeyEvent.KEYCODE_SPACE))
        assertEquals(PlaybackShortcut.SeekBack, shortcut(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(PlaybackShortcut.SeekForward, shortcut(KeyEvent.KEYCODE_DPAD_RIGHT))
    }

    @Test
    fun ctrlArrowsSkipTracks() {
        assertEquals(PlaybackShortcut.Previous, shortcut(KeyEvent.KEYCODE_DPAD_LEFT, ctrl = true))
        assertEquals(PlaybackShortcut.Next, shortcut(KeyEvent.KEYCODE_DPAD_RIGHT, ctrl = true))
    }

    @Test
    fun otherModifiersAndKeysAreLeftToTheSystem() {
        assertNull(shortcut(KeyEvent.KEYCODE_SPACE, ctrl = true))
        assertNull(shortcut(KeyEvent.KEYCODE_SPACE, shift = true))
        assertNull(shortcut(KeyEvent.KEYCODE_DPAD_LEFT, alt = true))
        assertNull(shortcut(KeyEvent.KEYCODE_DPAD_RIGHT, meta = true))
        assertNull(shortcut(KeyEvent.KEYCODE_A))
        assertNull(shortcut(KeyEvent.KEYCODE_DPAD_UP))
    }
}
