/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.playback

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import `in`.melo.data.stats.ListeningMeter
import `in`.melo.data.stats.ListeningStats
import `in`.melo.data.stats.MeteredTrack
import `in`.melo.data.stats.isMusicId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Feeds the player's state to a [ListeningMeter] and writes what it credits to the stats store.
 * It runs a timer only while something is playing, and saves to disk when playback pauses, a track changes
 * and every minute of continuous listening.
 */
internal class ListeningRecorder(
    context: Context,
    private val player: Player,
    private val scope: CoroutineScope,
) : AutoCloseable {
    private val store = ListeningStats.store(context)
    private val meter = ListeningMeter { credit -> store.record(credit) }
    private var ticker: Job? = null
    private var lastSaved = 0L

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            sample()
            if (isPlaying) startTicker() else { stopTicker(); save() }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            sample(repeated = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
            save()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // The length of a track is often known only once it is ready.
            if (playbackState == Player.STATE_READY) sample()
        }
    }

    fun start() {
        player.addListener(listener)
        if (player.isPlaying) { sample(); startTicker() }
    }

    private fun sample(repeated: Boolean = false) {
        meter.update(SystemClock.elapsedRealtime(), System.currentTimeMillis(), player.isPlaying, meteredTrack(), repeated)
    }

    private fun meteredTrack(): MeteredTrack? {
        val item = player.currentMediaItem ?: return null
        val id = item.mediaId.takeIf(::isMusicId) ?: return null
        val meta = item.mediaMetadata
        val title = meta.title?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
            ?: meta.extras?.getInt("duration")?.toLong()?.takeIf { it > 0 } ?: 0L
        return MeteredTrack(
            id = id,
            title = title,
            artist = meta.artist?.toString().orEmpty(),
            album = meta.extras?.getString("album")?.takeIf { it.isNotBlank() } ?: meta.albumTitle?.toString().orEmpty(),
            artwork = meta.artworkUri?.toString(),
            durationMs = duration,
        )
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (true) {
                delay(TICK_MS)
                sample()
                if (SystemClock.elapsedRealtime() - lastSaved >= SAVE_EVERY_MS) save()
            }
        }
    }

    private fun stopTicker() { ticker?.cancel(); ticker = null }

    private fun save() {
        lastSaved = SystemClock.elapsedRealtime()
        scope.launch(Dispatchers.IO) { store.flush() }
    }

    override fun close() {
        player.removeListener(listener)
        stopTicker()
        sample()
        store.flush()
    }

    private companion object {
        const val TICK_MS = 10_000L
        const val SAVE_EVERY_MS = 60_000L
    }
}
