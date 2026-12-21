package com.my.kizzy.gateway.entities.presence

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Presence(
    @SerialName("activities")
    val activities: List<Activity?>?,
    @SerialName("afk")
    val afk: Boolean? = true,
    @SerialName("since")
    val since: Long? = 0L,
    @SerialName("status")
    val status: String? = "online",
)

/**
 * Whether [other] would put up the same card: every field equal except `since`,
 * and timestamps within [toleranceMs]. Timestamps are recomputed from the
 * player's position on every push, so two pushes of one unchanged track never
 * agree to the millisecond; a difference under a couple of seconds is not one
 * anyone can see on the card.
 */
fun Presence.isEquivalentTo(other: Presence, toleranceMs: Long): Boolean {
    if (afk != other.afk || status != other.status) return false
    val mine = activities.orEmpty()
    val theirs = other.activities.orEmpty()
    if (mine.size != theirs.size) return false
    return mine.indices.all { i ->
        val a = mine[i]
        val b = theirs[i]
        if (a == null || b == null) return@all a == b
        a.copy(timestamps = null) == b.copy(timestamps = null) &&
            a.timestamps.closeTo(b.timestamps, toleranceMs)
    }
}

private fun Timestamps?.closeTo(other: Timestamps?, toleranceMs: Long): Boolean {
    if (this == null || other == null) return this == other
    return start.closeTo(other.start, toleranceMs) && end.closeTo(other.end, toleranceMs)
}

private fun Long?.closeTo(other: Long?, toleranceMs: Long): Boolean {
    if (this == null || other == null) return this == other
    return kotlin.math.abs(this - other) < toleranceMs
}
