/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.muzo

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import `in`.melo.data.addons.AddonClient
import `in`.melo.data.youtube.TrackMatcher
import `in`.melo.data.youtube.YTM_TRACK_PREFIX
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Tells Muzo Data which YouTube recordings Melo plays, so it can add the ones it lacks and
 * serve them lossless later. Only while a Muzo key is saved. What is sent is a list of video
 * ids and nothing else: no key, no account, no titles, no times, no counts. Each id goes
 * once, in batches, so the order and moment of each play are not given away.
 */
object MuzoCatalogue {
    private const val TAG = "MeloMuzoCatalogue"
    private const val ENDPOINT = "https://data.kouzu.in/api/v1/stream/add"
    private const val PREFS = "melo_muzo_catalogue"
    private const val PENDING = "pending"
    private const val SENT = "sent"

    /** At this many waiting ids a batch goes at once; fewer wait for [WAIT_MS]. */
    internal const val BATCH = 50
    /** The server takes up to this many ids per call. */
    internal const val MAX_PER_CALL = 1000
    private const val WAIT_MS = 10 * 60 * 1000L
    /** Ids already sent, remembered so they are not sent again; the oldest are forgotten past this. */
    internal const val SENT_MEMORY = 5000

    private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var prefs: SharedPreferences? = null
    private val pending = LinkedHashSet<String>()
    private val sent = LinkedHashSet<String>()
    private var waiting: Job? = null
    private var sending = false

    private fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        pending += p.getString(PENDING, null).orEmpty().split(',').filter(VIDEO_ID::matches)
        sent += p.getString(SENT, null).orEmpty().split(',').filter(VIDEO_ID::matches)
        prefs = p
    }

    /** The YouTube video a queued item plays from, read from its media id; null when there is none. */
    internal fun videoIdOf(mediaId: String?, matched: (String) -> String? = TrackMatcher::known): String? {
        if (mediaId.isNullOrBlank()) return null
        val id = if (mediaId.startsWith(YTM_TRACK_PREFIX)) mediaId.removePrefix(YTM_TRACK_PREFIX).substringBefore('?')
        else runCatching { matched(mediaId) }.getOrNull()
        return id?.takeIf(VIDEO_ID::matches)
    }

    /** Notes that the item [mediaId] is playing. Does nothing without a Muzo key. */
    fun played(context: Context, mediaId: String?) {
        Muzo.init(context)
        if (!Muzo.settings.value.hasKey) return
        val id = videoIdOf(mediaId) ?: return
        synchronized(this) {
            init(context)
            if (id in sent || !pending.add(id)) return
            save()
            if (pending.size >= BATCH) send()
            else if (waiting?.isActive != true) waiting = scope.launch { delay(WAIT_MS); synchronized(this@MuzoCatalogue) { send() } }
        }
    }

    /** Sends what is waiting, in calls of up to [MAX_PER_CALL]. Kept for later if the call fails. */
    private fun send() {
        if (sending || pending.isEmpty()) return
        waiting?.cancel()
        waiting = null
        sending = true
        val batch = pending.toList()
        scope.launch {
            val delivered = batch.chunked(MAX_PER_CALL).filter(::post).flatten()
            synchronized(this@MuzoCatalogue) {
                sending = false
                if (!Muzo.settings.value.hasKey) { pending.clear(); save(); return@launch }
                pending -= delivered.toSet()
                sent += delivered
                trimSent(sent, SENT_MEMORY)
                save()
                // What failed waits for the next play, or the next timer.
                if (pending.isNotEmpty() && waiting?.isActive != true) {
                    waiting = scope.launch { delay(WAIT_MS); synchronized(this@MuzoCatalogue) { send() } }
                }
            }
        }
    }

    private fun post(ids: List<String>): Boolean {
        val body = JSONObject().put("ids", JSONArray(ids)).toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(ENDPOINT).post(body)
            .header("Accept", "application/json")
            .header("User-Agent", "Melo")
            .build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) Log.w(TAG, "stream/add: HTTP ${response.code}")
                response.isSuccessful
            }
        }.onFailure { Log.w(TAG, "stream/add: ${it.javaClass.simpleName}") }.getOrDefault(false)
    }

    private fun save() {
        prefs?.edit {
            putString(PENDING, pending.joinToString(","))
            putString(SENT, sent.joinToString(","))
        }
    }

    /** Drops the oldest of [ids] until at most [max] are left. */
    internal fun trimSent(ids: LinkedHashSet<String>, max: Int) {
        val extra = ids.size - max
        if (extra <= 0) return
        val iterator = ids.iterator()
        repeat(extra) { iterator.next(); iterator.remove() }
    }

    /** Melo's client, so offline mode holds these back too. */
    private val client by lazy { AddonClient.client.newBuilder().callTimeout(20, TimeUnit.SECONDS).build() }
}
