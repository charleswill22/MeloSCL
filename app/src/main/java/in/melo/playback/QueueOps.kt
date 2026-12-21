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

/**
 * Small queue rules kept free of the player, so they can be tested on their own.
 */
internal object QueueOps {
    /** Whether [index] still points at an item of a queue of [count] items; a screen can hold an old index. */
    fun validIndex(index: Int, count: Int): Boolean = index in 0 until count

    /** Whether moving [from] to [to] is possible in a queue of [count] items. */
    fun validMove(from: Int, to: Int, count: Int): Boolean = validIndex(from, count) && validIndex(to, count)

    /**
     * Whether autoplay may add songs after the list. Under Repeat all the list starts over instead, so
     * autoplay waits; with Repeat one or no repeat it carries on as before.
     */
    fun autoplayMayExtend(autoplayOn: Boolean, repeatMode: Int): Boolean =
        autoplayOn && repeatMode != Player.REPEAT_MODE_ALL

    /**
     * The queue put back in [original] order when shuffle is turned off, as the tracks before and after
     * the one playing ([items] at [current]). Only tracks still in the queue come back. A track that
     * was not in the original order, such as a radio track or one added later, keeps playing: it sits
     * after the last original track played before it, and the other added tracks follow the list.
     * Null when nothing is playing.
     */
    fun <T> unshuffle(original: List<T>, items: List<T>, current: Int, id: (T) -> String): Pair<List<T>, List<T>>? {
        val playing = items.getOrNull(current) ?: return null
        // How many of each track the queue still holds, so a removed track does not come back.
        val left = HashMap<String, Int>()
        items.forEach { left.merge(id(it), 1, Int::plus) }
        val kept = original.filter { track ->
            val n = left[id(track)] ?: 0
            if (n > 0) { left[id(track)] = n - 1; true } else false
        }
        // What is left over was never in the original order; the track playing stays where it is.
        val extras = ArrayList<T>()
        val unmatched = HashMap<String, Int>(left)
        val playingId = id(playing)
        val playingKept = kept.any { id(it) == playingId }
        items.forEachIndexed { i, track ->
            if (i == current) return@forEachIndexed
            val n = unmatched[id(track)] ?: 0
            if (n > 0) { unmatched[id(track)] = n - 1; extras += track }
        }
        val anchor = if (playingKept) {
            kept.indexOfFirst { id(it) == playingId }
        } else {
            val keptIds = kept.mapTo(HashSet(), id)
            val previous = items.take(current).lastOrNull { id(it) in keptIds }
            previous?.let { p -> kept.indexOfFirst { id(it) == id(p) } } ?: -1
        }
        return if (playingKept) {
            kept.take(anchor) to kept.drop(anchor + 1) + extras
        } else {
            kept.take(anchor + 1) to kept.drop(anchor + 1) + extras
        }
    }

    /**
     * Which queue row to remove for a song the screen shows at [shownAt]. A song can be in the queue
     * twice, so the row the person touched wins while it still holds that song; the track playing is
     * never removed. Null when the song is no longer in the queue.
     */
    fun removalIndex(ids: List<String>, songId: String, shownAt: Int?, current: Int): Int? {
        if (shownAt != null && shownAt != current && ids.getOrNull(shownAt) == songId) return shownAt
        return ids.indices.firstOrNull { ids[it] == songId && it != current }
    }
}

/** How often the player's position is read for the screens. */
internal object PositionTicks {
    const val PLAYING_MS = 300L
    const val IDLE_MS = 1_000L

    /** Whether the position can be moving: playing, or set to play and still loading. */
    fun needed(isPlaying: Boolean, playWhenReady: Boolean, playbackState: Int): Boolean =
        isPlaying || (playWhenReady && playbackState == Player.STATE_BUFFERING)
}
