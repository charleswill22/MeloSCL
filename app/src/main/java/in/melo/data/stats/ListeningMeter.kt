/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.stats

/** What the meter needs to know about the track on the player. */
data class MeteredTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val artwork: String?,
    /** The track's length, or 0 while it is unknown. */
    val durationMs: Long,
)

/**
 * Turns the player's state into listening credits.
 *
 * Time is measured, not read off the position: each call credits the monotonic time since the previous call to
 * the track that was playing then, so a seek cannot add time and a pause adds none. The step between two calls
 * is capped at [MAX_STEP_MS], so a stalled process cannot hand a whole afternoon to the track on screen; the
 * caller ticks about every 10 seconds while playing, and a missed tick costs at most that cap, which makes the
 * totals err low rather than high.
 *
 * A play counts once per play of a track, when the time listened reaches half its length, at most four minutes
 * and at least 30 seconds. A track that runs again (repeat one) is a new play. A session ends after
 * [SESSION_GAP_MS] without listening.
 */
class ListeningMeter(private val sink: (ListenCredit) -> Unit) {
    private var track: MeteredTrack? = null
    private var playing = false
    private var lastAt = 0L
    private var listened = 0L
    private var counted = false
    private var lastCreditWall = 0L

    /**
     * Reports the player's present state. [elapsedMs] is a monotonic clock, [wallMs] the wall clock the credit is
     * dated with. Call it on every play, pause and track change, and on a timer while playing.
     */
    @Synchronized
    fun update(elapsedMs: Long, wallMs: Long, isPlaying: Boolean, now: MeteredTrack?, repeated: Boolean = false) {
        val before = track
        if (before != null && playing) {
            val step = (elapsedMs - lastAt).coerceIn(0L, MAX_STEP_MS)
            if (step > 0) credit(before, step, wallMs)
        }
        // The length can arrive after the track started; keep the newest known one.
        if (now != null && before != null && now.id == before.id && !repeated) {
            track = now.copy(durationMs = now.durationMs.takeIf { it > 0 } ?: before.durationMs)
        } else {
            track = now
            listened = 0L
            counted = false
        }
        playing = isPlaying && now != null
        lastAt = elapsedMs
    }

    private fun credit(from: MeteredTrack, step: Long, wallMs: Long) {
        listened += step
        val reached = !counted && listened >= threshold(from.durationMs)
        if (reached) counted = true
        val startsSession = lastCreditWall == 0L || wallMs - lastCreditWall > SESSION_GAP_MS
        lastCreditWall = wallMs
        sink(ListenCredit(from.id, from.title, from.artist, from.album, from.artwork, step, reached, startsSession, wallMs))
    }

    companion object {
        const val MAX_STEP_MS = 30_000L
        const val SESSION_GAP_MS = 15 * 60_000L
        private const val PLAY_FLOOR_MS = 30_000L
        private const val PLAY_CEILING_MS = 4 * 60_000L

        /** Listening time that makes a play: half the track, between 30 seconds and four minutes. */
        fun threshold(durationMs: Long): Long =
            if (durationMs > 0) minOf((durationMs / 2).coerceIn(PLAY_FLOOR_MS, PLAY_CEILING_MS), durationMs * 9 / 10) else PLAY_FLOOR_MS
    }
}

/**
 * Whether a track id is music. Spotify episodes, podcast shows and the audiobook add-on's chapters are spoken
 * word, so they are left out of music listening. A podcast episode that YouTube Music queues as a plain track
 * cannot be told apart by its id and is counted.
 */
fun isMusicId(id: String): Boolean =
    id.isNotBlank() && !id.startsWith("spotify:episode:") && !id.startsWith("ytm:podcast:") && !id.startsWith("addon:librivox:")
