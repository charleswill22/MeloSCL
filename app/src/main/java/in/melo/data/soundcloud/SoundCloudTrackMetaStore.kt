/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.soundcloud

import java.util.concurrent.ConcurrentHashMap

/** Auxiliary SoundCloud track metadata kept in memory alongside Melo's [in.melo.data.Music]. */
data class SoundCloudTrackMeta(
    val trackId: Long,
    val title: String,
    val artist: String,
    val artistId: Long? = null,
    val durationMs: Int = 0,
    val trackAuthorization: String? = null,
    val permalinkUrl: String? = null,
    val isGoPlus: Boolean = false,
    val liked: Boolean = false,
    val qualityLabel: String = "",
)

object SoundCloudTrackMetaStore {
    private val map = ConcurrentHashMap<Long, SoundCloudTrackMeta>()

    fun put(meta: SoundCloudTrackMeta) {
        val existing = map[meta.trackId]
        map[meta.trackId] = if (existing == null) meta else meta.copy(
            trackAuthorization = meta.trackAuthorization ?: existing.trackAuthorization,
            permalinkUrl = meta.permalinkUrl ?: existing.permalinkUrl,
            artistId = meta.artistId ?: existing.artistId,
            liked = meta.liked || existing.liked,
            qualityLabel = meta.qualityLabel.ifEmpty { existing.qualityLabel },
        )
    }

    fun get(trackId: Long): SoundCloudTrackMeta? = map[trackId]

    fun updateLiked(trackId: Long, liked: Boolean) {
        map[trackId]?.let { map[trackId] = it.copy(liked = liked) }
    }

    fun updateQuality(trackId: Long, qualityLabel: String) {
        map[trackId]?.let { map[trackId] = it.copy(qualityLabel = qualityLabel) }
    }
}
