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

/** When the intent that opened the app is new, rather than the old one coming back. */
internal object LaunchIntents {
    /**
     * Whether the launch intent should be acted on: only on a first start, and not when Android
     * reopens the app from Recents with the intent it was first opened with.
     */
    fun isFresh(firstStart: Boolean, flags: Int): Boolean =
        firstStart && flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
}
