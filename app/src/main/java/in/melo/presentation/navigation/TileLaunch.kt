/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.presentation.navigation

import android.os.SystemClock
import androidx.compose.ui.graphics.TransformOrigin

/**
 * Where a Speed Dial tile was when it was tapped, so the page it opens can grow out of it, the
 * way an app opens from a phone's home screen, and shrink back into it on the way back.
 *
 * The tile arms it on tap; the page transitions read it. A tap that does not open a page (a
 * song tile, which just plays) leaves it to go stale after [ARM_WINDOW_MS].
 */
internal object TileLaunch {
    private data class Armed(val origin: TransformOrigin, val at: Long)
    private data class Opened(val origin: TransformOrigin, val route: String)

    @Volatile private var armed: Armed? = null
    @Volatile private var opened: Opened? = null

    /** A tile at [origin] (its centre, as a fraction of the window) was tapped. */
    fun arm(origin: TransformOrigin) {
        armed = Armed(origin, SystemClock.uptimeMillis())
    }

    /**
     * The tile a page opening from [from] to [to] grows out of, or null when it is not opening
     * from a tile. Asked by both the page coming in and the page going out, so it is not used up.
     */
    fun opening(from: String?, to: String?, isPop: Boolean): TransformOrigin? {
        if (isPop || from != Screen.Home.route || to == null || to == from) return null
        val tap = armed
        if (tap == null || SystemClock.uptimeMillis() - tap.at > ARM_WINDOW_MS) {
            // Home opened this page some other way: a later back must not shrink into an old tile.
            opened = null
            return null
        }
        opened = Opened(tap.origin, to)
        return tap.origin
    }

    /** The tile a page going back from [from] to Home shrinks into, or null. */
    fun closing(from: String?, to: String?, isPop: Boolean): TransformOrigin? {
        if (!isPop || to != Screen.Home.route) return null
        val page = opened ?: return null
        return page.origin.takeIf { page.route == from }
    }

    private const val ARM_WINDOW_MS = 1_000L
}
