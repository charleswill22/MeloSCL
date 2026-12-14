/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.youtube

import android.os.SystemClock
import android.util.Log
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException

/**
 * Whether YouTube is turning this connection away with its "confirm you're not a bot" check.
 * Such a refusal holds for every track and every retry for a while, so once one is seen the
 * other sources are asked first, until YouTube plays a track again or [HOLD_MS] passes.
 */
object YouTubeBlock {
    private const val TAG = "MeloYouTubeBlock"
    internal const val HOLD_MS = 10 * 60 * 1000L

    @Volatile private var until = 0L

    val active: Boolean get() = SystemClock.elapsedRealtime() < until

    fun refused() {
        if (!active) Log.i(TAG, "YouTube is asking to confirm this is not a bot; other sources go first for now")
        until = SystemClock.elapsedRealtime() + HOLD_MS
    }

    fun cleared() {
        if (until == 0L) return
        until = 0L
        Log.i(TAG, "YouTube plays again")
    }

    /** Whether [error], or one of its causes, is YouTube's bot check. */
    fun isBotCheck(error: Throwable?): Boolean =
        generateSequence(error) { it.cause }.take(12).any { it is SignInConfirmNotBotException }
}
