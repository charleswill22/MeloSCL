/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.together

/**
 * This device's offset from the Together server's clock.
 *
 * Everything a room shares is on the server's timeline, a position and the server time it was true
 * at, so this is what lets a device be in time at all. The method is NTP's over one WebSocket: each
 * ping is stamped on the way out and the pong carries the server's own reading.
 *
 * ```
 * offset    = serverMs - (t0 + t1) / 2
 * roundTrip = t1 - t0
 * ```
 *
 * The error is at most half the round trip, which is why the sample with the smallest round trip
 * wins rather than the newest or an average: on mobile data one ping delayed behind a radio wake-up
 * is off by hundreds of milliseconds, and averaging would fold that in.
 *
 * The local half is a monotonic reading (`elapsedRealtime` on a phone). The wall clock is stepped
 * by the network, the user or DST, and every step would move this device's playhead.
 */
class ServerClock(private val localNowMs: () -> Long = { System.nanoTime() / 1_000_000L }) {

    private data class Sample(val offsetMs: Long, val roundTripMs: Long, val takenAtMs: Long)

    private val samples = ArrayDeque<Sample>()

    @Volatile
    var offsetMs: Long? = null
        private set

    @Volatile
    var roundTripMs: Long = 0
        private set

    /** True once at least one round trip has completed. */
    val synced: Boolean get() = offsetMs != null

    @Synchronized
    fun record(sentAtLocalMs: Long, serverMs: Long, receivedAtLocalMs: Long) {
        val roundTrip = (receivedAtLocalMs - sentAtLocalMs).coerceAtLeast(0)
        val midpoint = sentAtLocalMs + roundTrip / 2
        samples.addLast(Sample(serverMs - midpoint, roundTrip, receivedAtLocalMs))
        while (samples.size > WINDOW) samples.removeFirst()
        // Old samples go first, or one lucky early round trip would pin the offset for the whole
        // session while the two clocks drift apart by milliseconds a minute.
        val cutoff = receivedAtLocalMs - SAMPLE_TTL_MS
        val usable = samples.filter { it.takenAtMs >= cutoff }.ifEmpty { samples.toList() }
        val best = usable.minBy { it.roundTripMs }
        offsetMs = best.offsetMs
        roundTripMs = best.roundTripMs
    }

    /** The server's clock, read from here. Null until the first pong lands. */
    fun serverNowMs(): Long? = offsetMs?.let { localNowMs() + it }

    @Synchronized
    fun reset() {
        samples.clear()
        offsetMs = null
        roundTripMs = 0
    }

    /** This device's monotonic reading, for stamping a ping. */
    fun nowMs(): Long = localNowMs()

    private companion object {
        const val WINDOW = 12
        const val SAMPLE_TTL_MS = 120_000L
    }
}

/**
 * Where [id] stands in the room's running order. A queue keeps its history and can hold the playing
 * track twice, so the server's own index is trusted first when it names this track; failing that,
 * the copy nearest it wins, ahead of it before behind it.
 */
fun roomQueueIndexOf(queue: RoomQueue, playback: RoomPlayback, id: String?): Int {
    if (id == null) return -1
    val items = queue.items
    val hint = if (playback.queueSeq == queue.seq) playback.queueIndex else queue.index
    if (hint in items.indices && items[hint].videoId == id) return hint
    var best = -1
    var bestDistance = Int.MAX_VALUE
    for (i in items.indices) {
        if (items[i].videoId != id) continue
        val distance = if (i >= hint) i - hint else (hint - i) * 2 + 1
        if (distance < bestDistance) {
            best = i
            bestDistance = distance
        }
    }
    return best
}

/** Where the room should be in its track at [serverNowMs]: the anchored position plus the time since. */
fun roomPositionAt(playback: RoomPlayback, serverNowMs: Long?): Long? {
    val track = playback.track ?: return null
    if (!playback.isPlaying) return playback.positionMs
    val now = serverNowMs ?: return playback.effectivePositionMs
    val position = playback.positionMs + (now - playback.anchorMs).coerceAtLeast(0)
    val duration = track.durationMs
    return if (duration != null && duration > 0) minOf(position, duration) else position
}
