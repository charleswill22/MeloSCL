/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.soundcloud

import `in`.melo.data.youtube.MatchQuery
import `in`.melo.data.youtube.TrackMatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

enum class SoundCloudStreamProtocol { Progressive, Hls, EncryptedHls }

data class SoundCloudTranscoding(
    val url: String,
    val preset: String,
    val quality: String,
    val snipped: Boolean,
    val protocol: String,
)

sealed interface SoundCloudStreamResolution {
    data class Direct(
        val url: String,
        val protocol: SoundCloudStreamProtocol,
        val qualityBadge: String,
        val durationMs: Int,
    ) : SoundCloudStreamResolution

    data class YouTubeFallback(
        val videoId: String,
        val query: MatchQuery,
    ) : SoundCloudStreamResolution

    data class GoPlusUnavailable(
        val trackTitle: String,
    ) : SoundCloudStreamResolution
}

class SoundCloudGoPlusException(val trackTitle: String) :
    IOException("SoundCloud Go+ track cannot be accessed without Go+: $trackTitle")

/** Emits user-visible playback notices (e.g. Go+ track unavailable even on YouTube fallback). */
object SoundCloudPlaybackNotice {
    private val mutable = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = mutable.asSharedFlow()

    fun emitGoPlusUnavailable(trackTitle: String) {
        mutable.tryEmit(trackTitle)
    }
}

/**
 * Resolves SoundCloud track audio streams following MotlySCL's transcoding ranking (`stream.rs`),
 * rejecting 30s previews and CENC DRM. For SoundCloud Go+ tracks on Free accounts, automatically
 * falls back to YouTube Music via [TrackMatcher]; if no match exists, returns [SoundCloudStreamResolution.GoPlusUnavailable].
 */
object SoundCloudStreamResolver {

    fun isPreviewUrl(url: String): Boolean {
        val lower = url.lowercase()
        return "/preview/" in lower ||
            "/0/30/" in lower ||
            "cf-preview-media.sndcdn.com" in lower ||
            "preview_mp3" in lower
    }

    fun isProgressiveProtocol(proto: String): Boolean = proto == "progressive" || proto == "http"

    /**
     * Filters out CENC DRM (`ctr-`/`cbc-`), snipped previews, and `abr_*` master playlists,
     * while allowing progressive, standard HLS, and AES-128 `encrypted-hls` sorted by quality.
     * Ported from MotlySCL `stream.rs::rank_transcodings_inner`.
     */
    fun rankTranscodings(
        transcodings: List<SoundCloudTranscoding>,
        preferHq: Boolean,
        preferProgressive: Boolean = true,
    ): List<SoundCloudTranscoding> {
        return transcodings
            .filter { t ->
                if (t.snipped) return@filter false
                if (isPreviewUrl(t.url)) return@filter false
                val proto = t.protocol.lowercase()
                val preset = t.preset.lowercase()
                if (proto.startsWith("ctr-") || proto.startsWith("cbc-") || "cenc" in proto) return@filter false
                if (preset.startsWith("abr_")) return@filter false
                true
            }
            .sortedWith(compareBy({ qualityRank(it, preferHq) }, { protocolRank(it, preferProgressive) }))
    }

    private fun qualityRank(t: SoundCloudTranscoding, preferHq: Boolean): Int {
        val preset = t.preset.lowercase()
        val isHqFlag = t.quality.equals("hq", ignoreCase = true)
        return if (preferHq) {
            when {
                preset == "aac_256k" || isHqFlag -> 0
                preset == "aac_160k" -> 1
                preset.startsWith("mp3_") -> 2
                preset.startsWith("opus_") -> 3
                preset == "aac_96k" || preset.startsWith("aac_") -> 4
                else -> 5
            }
        } else {
            when {
                preset.startsWith("mp3_") -> 0
                preset == "aac_160k" -> 1
                preset.startsWith("opus_") -> 2
                preset.startsWith("aac_") -> 3
                preset == "aac_256k" || isHqFlag -> 4
                else -> 5
            }
        }
    }

    private fun protocolRank(t: SoundCloudTranscoding, preferProgressive: Boolean): Int {
        val proto = t.protocol.lowercase()
        val isAes = proto == "encrypted-hls" || "/encrypted-hls" in t.url.lowercase()
        if (isAes) return 2
        val progressive = isProgressiveProtocol(proto)
        return if (preferProgressive) {
            if (progressive) 0 else 1
        } else {
            if (progressive) 1 else 0
        }
    }

    internal fun qualityBadgeOf(t: SoundCloudTranscoding): String {
        val preset = t.preset.lowercase()
        return when {
            preset == "aac_256k" || t.quality.equals("hq", ignoreCase = true) -> "256K AAC"
            preset == "aac_160k" -> "160K AAC"
            preset.startsWith("mp3_") -> "MP3 128"
            preset.startsWith("opus_") -> "OPUS"
            preset.startsWith("aac_") -> "AAC"
            else -> "SQ"
        }
    }

    /**
     * Blocking: resolves a SoundCloud track for playback or download.
     * Never returns a 30-second preview: Go+ tracks without full access automatically fall back
     * to YouTube Music via [TrackMatcher], or return [SoundCloudStreamResolution.GoPlusUnavailable].
     */
    fun resolve(
        trackId: Long,
        titleHint: String = "",
        artistHint: String = "",
        durationHintMs: Int = 0,
        preferHq: Boolean = SoundCloudAccount.isGoPlus,
        preferProgressive: Boolean = true,
    ): SoundCloudStreamResolution {
        val trackJson = JSONObject(SoundCloudClient.apiGet("${SoundCloudClient.API_V2}/tracks/$trackId"))
        val parsed = SoundCloudCatalog.parseTrack(trackJson)
        val title = parsed?.title ?: titleHint.ifBlank { SoundCloudTrackMetaStore.get(trackId)?.title.orEmpty() }
        val artist = parsed?.subtitle ?: artistHint.ifBlank { SoundCloudTrackMetaStore.get(trackId)?.artist.orEmpty() }
        val fullDuration = trackJson.optLong("full_duration", 0L)
        val duration = trackJson.optLong("duration", 0L)
        val durationMs = (if (fullDuration > 0L) fullDuration else duration)
            .takeIf { it > 0L }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
            ?: durationHintMs

        val policy = trackJson.optString("policy")
        val monetization = trackJson.optString("monetization_model")
        val access = trackJson.optString("access")
        val isGoPlusRestricted = policy == "SNIP" ||
            access == "preview" ||
            access == "blocked" ||
            ((monetization == "SUB_HIGH_TIER" || monetization == "SUB_MID_TIER") && !SoundCloudAccount.isGoPlus)

        val trackAuth = trackJson.optString("track_authorization").takeIf { it.isNotBlank() && it != "null" }
            ?: SoundCloudTrackMetaStore.get(trackId)?.trackAuthorization

        val transcodings = parseTranscodings(trackJson.optJSONObject("media")?.optJSONArray("transcodings"))
        val ranked = rankTranscodings(transcodings, preferHq = preferHq, preferProgressive = preferProgressive)

        if (ranked.isNotEmpty() && !(isGoPlusRestricted && !SoundCloudAccount.isGoPlus)) {
            for (candidate in ranked) {
                val resolvedUrl = resolveTranscodingUrl(candidate.url, trackAuth) ?: continue
                if (isPreviewUrl(resolvedUrl)) continue
                val proto = when {
                    isProgressiveProtocol(candidate.protocol.lowercase()) -> SoundCloudStreamProtocol.Progressive
                    candidate.protocol.equals("encrypted-hls", ignoreCase = true) ||
                        "/encrypted-hls" in candidate.url.lowercase() -> SoundCloudStreamProtocol.EncryptedHls
                    else -> SoundCloudStreamProtocol.Hls
                }
                val badge = qualityBadgeOf(candidate)
                SoundCloudTrackMetaStore.updateQuality(trackId, badge)
                return SoundCloudStreamResolution.Direct(
                    url = resolvedUrl,
                    protocol = proto,
                    qualityBadge = badge,
                    durationMs = durationMs,
                )
            }
        }

        // Go+ / restricted / snippet-only track: automatically fall back to YouTube Music via TrackMatcher.
        if (isGoPlusRestricted || transcodings.any { it.snipped } || ranked.isEmpty()) {
            val query = MatchQuery(
                key = "sc:$trackId",
                title = title,
                artists = artist,
                durationMs = durationMs,
            )
            val videoId = runCatching { TrackMatcher.resolve(query) }.getOrNull()
            if (!videoId.isNullOrBlank()) {
                SoundCloudTrackMetaStore.updateQuality(trackId, "YTM")
                return SoundCloudStreamResolution.YouTubeFallback(videoId = videoId, query = query)
            }
            return SoundCloudStreamResolution.GoPlusUnavailable(trackTitle = title.ifBlank { "SoundCloud Go+" })
        }

        throw SoundCloudFailure("No playable SoundCloud stream found for track $trackId")
    }

    internal fun parseTranscodings(arr: JSONArray?): List<SoundCloudTranscoding> {
        if (arr == null) return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val url = obj.optString("url").takeIf(String::isNotBlank) ?: continue
                val format = obj.optJSONObject("format")
                add(
                    SoundCloudTranscoding(
                        url = url,
                        preset = obj.optString("preset"),
                        quality = obj.optString("quality"),
                        snipped = obj.optBoolean("snipped", false),
                        protocol = format?.optString("protocol").orEmpty(),
                    ),
                )
            }
        }
    }

    private fun resolveTranscodingUrl(transcodingUrl: String, trackAuth: String?): String? {
        val target = buildString {
            append(transcodingUrl)
            if (!trackAuth.isNullOrBlank() && "track_authorization=" !in transcodingUrl) {
                append(if ('?' in transcodingUrl) '&' else '?')
                append("track_authorization=").append(trackAuth)
            }
        }
        return runCatching {
            val body = SoundCloudClient.apiGet(target, authenticated = true)
            JSONObject(body).optString("url").takeIf { it.isNotBlank() && it != "null" }
        }.getOrNull()
    }
}
