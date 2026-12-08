/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.soundcloud

import android.content.Context
import androidx.core.content.edit
import `in`.melo.data.Music
import `in`.melo.data.MusicKind
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local hybrid overlay for SoundCloud likes.
 *
 * SoundCloud's account likes are still read from the signed-in account, while like/unlike actions
 * made inside MeloSCL are persisted locally and merged on top of remote likes so favorites work
 * reliably without hitting DataDome-gated write endpoints.
 */
object SoundCloudLocalLikesStore {
    private const val PREFS_NAME = "soundcloud_local_likes"
    private const val KEY_ADDED = "added_tracks_v1"
    private const val KEY_REMOVED = "removed_ids_v1"

    private var app: Context? = null
    private val lock = Any()
    private val added = LinkedHashMap<String, Music>()
    private val removed = LinkedHashSet<String>()

    fun init(context: Context) {
        if (app != null) return
        app = context.applicationContext
        load()
    }

    fun like(track: Music) {
        if (!track.id.startsWith(SC_TRACK_PREFIX)) return
        synchronized(lock) {
            removed.remove(track.id)
            // Keep most recently liked tracks at the top.
            val snapshot = LinkedHashMap<String, Music>(added.size + 1)
            snapshot[track.id] = track.copy(mediaUri = null)
            for ((k, v) in added) {
                if (k != track.id) snapshot[k] = v
            }
            added.clear()
            added.putAll(snapshot)
            saveLocked()
        }
        track.id.removePrefix(SC_TRACK_PREFIX).toLongOrNull()?.let {
            SoundCloudTrackMetaStore.updateLiked(it, true)
        }
    }

    fun unlike(trackId: String) {
        if (!trackId.startsWith(SC_TRACK_PREFIX)) return
        synchronized(lock) {
            added.remove(trackId)
            removed.add(trackId)
            saveLocked()
        }
        trackId.removePrefix(SC_TRACK_PREFIX).toLongOrNull()?.let {
            SoundCloudTrackMetaStore.updateLiked(it, false)
        }
    }

    fun mergeWithRemote(remoteTracks: List<Music>): List<Music> = synchronized(lock) {
        merge(added.values.toList(), removed, remoteTracks)
    }

    fun localAddedTracks(): List<Music> = synchronized(lock) {
        added.values.filterNot { it.id in removed }
    }

    internal fun merge(
        localAdded: List<Music>,
        localRemoved: Set<String>,
        remoteTracks: List<Music>,
    ): List<Music> {
        val out = ArrayList<Music>(localAdded.size + remoteTracks.size)
        val seen = HashSet<String>()
        for (track in localAdded) {
            if (track.id !in localRemoved && seen.add(track.id)) out.add(track)
        }
        for (track in remoteTracks) {
            if (track.id !in localRemoved && seen.add(track.id)) out.add(track)
        }
        return out
    }

    internal fun clearInMemoryForTest() = synchronized(lock) {
        added.clear()
        removed.clear()
    }

    private fun load() {
        synchronized(lock) {
            val prefs = app?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) ?: return
            added.clear()
            removed.clear()
            runCatching {
                val arr = JSONArray(prefs.getString(KEY_ADDED, "[]") ?: "[]")
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.startsWith(SC_TRACK_PREFIX) } ?: continue
                    val title = obj.optString("title").ifBlank { continue }
                    val track = Music(
                        id = id,
                        title = title,
                        subtitle = obj.optString("subtitle"),
                        kind = MusicKind.Track,
                        imageUrl = obj.optString("imageUrl").takeIf { it.isNotBlank() && it != "null" },
                        durationMs = obj.optInt("durationMs", 0),
                        ownerUsername = obj.optString("ownerUsername").takeIf { it.isNotBlank() && it != "null" },
                    )
                    added[id] = track
                }
            }
            runCatching {
                val arr = JSONArray(prefs.getString(KEY_REMOVED, "[]") ?: "[]")
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i)
                    if (id.startsWith(SC_TRACK_PREFIX)) removed.add(id)
                }
            }
        }
    }

    private fun saveLocked() {
        val prefs = app?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) ?: return
        val addedJson = JSONArray()
        for (track in added.values) {
            addedJson.put(
                JSONObject()
                    .put("id", track.id)
                    .put("title", track.title)
                    .put("subtitle", track.subtitle)
                    .put("imageUrl", track.imageUrl)
                    .put("durationMs", track.durationMs)
                    .put("ownerUsername", track.ownerUsername),
            )
        }
        val removedJson = JSONArray()
        for (id in removed) removedJson.put(id)
        prefs.edit {
            putString(KEY_ADDED, addedJson.toString())
            putString(KEY_REMOVED, removedJson.toString())
        }
    }
}
