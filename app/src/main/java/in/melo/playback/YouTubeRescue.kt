/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.playback

import android.net.Uri

/**
 * A track YouTube Music refused (a bot check, a block, a stream that never resolved) is asked
 * of every other source before it is given up: each enabled add-on, then JioSaavn, then
 * YouTube Music once more. The queue item is replaced by the same item with a [MARKER] on its
 * address, which makes Media3 build a new source for it; [MeloMediaSourceFactory] then asks the
 * add-ons first whether or not Direct Source Stream is on. An item already marked is not
 * rescued twice, so a track no source holds goes on to the usual retries and skips.
 */
internal object YouTubeRescue {
    const val MARKER = "rescue"

    fun isMarked(uri: Uri?): Boolean = uri?.getQueryParameter(MARKER) != null

    fun markedUri(uri: String): String = if ('?' in uri) "$uri&$MARKER=1" else "$uri?$MARKER=1"
}
