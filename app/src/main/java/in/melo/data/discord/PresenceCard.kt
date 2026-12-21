/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.discord

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/** How the user set the card up in Discord settings. */
data class CardStyle(
    val useDetails: Boolean = true,
    val status: String = "online",
    val activityType: String = "listening",
    val activityName: String = "",
    val button1Text: String = "",
    val button1Visible: Boolean = true,
    val button2Text: String = "",
    val button2Visible: Boolean = true,
)

/**
 * Everything one presence is built from, read from the player at [sampledAtMs].
 *
 * Kept so the next push can be compared with it before anything is sent: the
 * player reports far more changes than a card shows (a codec report, a speed
 * blend, a seek of a few hundred milliseconds, a buffering blip), and each of
 * those used to be a gateway write and an artwork lookup for an identical card.
 */
data class PresenceCard(
    val track: DiscordTrack,
    val positionMs: Long,
    val durationMs: Long,
    val speed: Float,
    val sampledAtMs: Long,
    val style: CardStyle,
    val audioQuality: String?,
) {
    /** The card's start and end in wall-clock time; see [DiscordRPC.timestamps]. */
    val times: Pair<Long, Long?> get() = DiscordRPC.timestamps(positionMs, durationMs, speed, sampledAtMs)

    /**
     * Whether [other] would put up the same card: same text, art, buttons and
     * settings, and a bar within [toleranceMs] of this one.
     */
    fun sameAs(other: PresenceCard?, toleranceMs: Long = TIMESTAMP_TOLERANCE_MS): Boolean {
        if (other == null) return false
        if (track != other.track || speed != other.speed || style != other.style || audioQuality != other.audioQuality) {
            return false
        }
        val (start, end) = times
        val (otherStart, otherEnd) = other.times
        if (abs(start - otherStart) >= toleranceMs) return false
        if ((end == null) != (otherEnd == null)) return false
        return end == null || abs(end - otherEnd!!) < toleranceMs
    }

    companion object {
        const val TIMESTAMP_TOLERANCE_MS = 2_000L
    }
}

/**
 * What the presence knows about the account's connection, for the settings page.
 * Process-wide because the playback service owns the socket and the settings
 * page only reads.
 */
object DiscordSessionState {
    private val mutableRejected = MutableStateFlow(false)

    /**
     * Discord refused the stored token (signed out elsewhere, password changed).
     * The presence has stopped for good until the user signs in again; before,
     * the settings page went on saying "connected" while nothing was published.
     */
    val authRejected: StateFlow<Boolean> = mutableRejected.asStateFlow()

    internal fun markRejected() {
        mutableRejected.value = true
    }

    /** A different account (or none): what was known about the last one no longer applies. */
    internal fun reset() {
        mutableRejected.value = false
    }
}
