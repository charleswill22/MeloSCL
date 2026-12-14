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

/** What a key on a hardware keyboard does to playback. */
enum class PlaybackShortcut { PlayPause, SeekBack, SeekForward, Previous, Next }

/** How far the arrow keys seek. */
const val SHORTCUT_SEEK_MS = 10_000L

/**
 * The playback shortcut for [keyCode] with these modifiers, or null. The activity catches
 * these before the screen does, except while a text field is taking typing.
 *
 * Space plays or pauses, Left and Right seek [SHORTCUT_SEEK_MS], and with Ctrl they skip to
 * the previous or next track. Any other modifier leaves the key to the system.
 */
fun playbackShortcut(keyCode: Int, ctrl: Boolean, alt: Boolean, shift: Boolean, meta: Boolean): PlaybackShortcut? {
    if (alt || shift || meta) return null
    return when (keyCode) {
        KeyEvent.KEYCODE_SPACE -> if (ctrl) null else PlaybackShortcut.PlayPause
        KeyEvent.KEYCODE_DPAD_LEFT -> if (ctrl) PlaybackShortcut.Previous else PlaybackShortcut.SeekBack
        KeyEvent.KEYCODE_DPAD_RIGHT -> if (ctrl) PlaybackShortcut.Next else PlaybackShortcut.SeekForward
        else -> null
    }
}
