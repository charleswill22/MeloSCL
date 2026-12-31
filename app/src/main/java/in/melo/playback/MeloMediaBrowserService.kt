/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.playback

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.annotation.OptIn
import androidx.media.MediaBrowserServiceCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import `in`.melo.MainActivity
import `in`.melo.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dedicated [MediaBrowserServiceCompat] bridging Android Auto's legacy media controller /
 * MediaPlaybackTemplate to [MeloPlaybackService] (Media3), mirroring Spotify's separation of
 * `CarAppService` and `MediaBrowserServiceCompat`.
 */
@OptIn(UnstableApi::class)
class MeloMediaBrowserService : MediaBrowserServiceCompat() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSession: MediaSessionCompat? = null
    private var browserFuture: ListenableFuture<MediaBrowser>? = null
    private var browser: MediaBrowser? = null
    private var artJob: Job? = null
    private var lastArtUri: Uri? = null
    private var lastArtBitmap: Bitmap? = null

    override fun onCreate() {
        super.onCreate()
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val session = MediaSessionCompat(this, "melo-media-browser-session").apply {
            setSessionActivity(sessionActivity)
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() { browser?.play() }
                override fun onPause() { browser?.pause() }
                override fun onSkipToNext() { browser?.seekToNext() }
                override fun onSkipToPrevious() { browser?.seekToPrevious() }
                override fun onSeekTo(pos: Long) { browser?.seekTo(pos) }
                override fun onCustomAction(action: String?, extras: Bundle?) {
                    val cmd = action ?: return
                    browser?.sendCustomCommand(SessionCommand(cmd, Bundle.EMPTY), Bundle.EMPTY)
                }
            })
            isActive = true
        }
        mediaSession = session
        sessionToken = session.sessionToken
        mutableToken.value = session.sessionToken
        connectToPlaybackService()
    }

    private fun connectToPlaybackService() {
        val token = SessionToken(this, ComponentName(this, MeloPlaybackService::class.java))
        val future = MediaBrowser.Builder(this, token).buildAsync()
        browserFuture = future
        future.addListener({
            runCatching {
                val connected = future.get()
                browser = connected
                syncFromPlayer(connected)
                connected.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (events.containsAny(
                                Player.EVENT_MEDIA_ITEM_TRANSITION,
                                Player.EVENT_MEDIA_METADATA_CHANGED,
                                Player.EVENT_IS_PLAYING_CHANGED,
                                Player.EVENT_PLAYBACK_STATE_CHANGED,
                                Player.EVENT_POSITION_DISCONTINUITY,
                                Player.EVENT_TIMELINE_CHANGED,
                            )
                        ) {
                            syncFromPlayer(connected)
                        }
                    }
                })
            }.onFailure { android.util.Log.w("MeloCarApp", "MeloMediaBrowserService connect failed", it) }
        }, mainExecutor)
    }

    private fun syncFromPlayer(player: MediaBrowser) {
        val session = mediaSession ?: return
        val item: MediaItem? = player.currentMediaItem
        val meta = item?.mediaMetadata
        val title = meta?.title?.toString().orEmpty()
        val artist = meta?.artist?.toString() ?: meta?.subtitle?.toString().orEmpty()
        val album = meta?.albumTitle?.toString() ?: artist
        val duration = player.duration.takeIf { it > 0 } ?: 0L
        val artUri = meta?.artworkUri

        if (title.isNotBlank() || artist.isNotBlank()) {
            val builder = MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, item?.mediaId ?: "")
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, album)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration)
            if (artUri != null) {
                builder.putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI, artUri.toString())
                if (artUri == lastArtUri && lastArtBitmap != null) {
                    builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, lastArtBitmap)
                } else {
                    loadArt(artUri, player)
                }
            }
            session.setMetadata(builder.build())
        }

        val stateCode = when {
            player.playbackState == Player.STATE_BUFFERING -> PlaybackStateCompat.STATE_BUFFERING
            player.isPlaying -> PlaybackStateCompat.STATE_PLAYING
            player.playbackState == Player.STATE_READY || item != null -> PlaybackStateCompat.STATE_PAUSED
            else -> PlaybackStateCompat.STATE_NONE
        }
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SEEK_TO

        val pb = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(stateCode, player.currentPosition.coerceAtLeast(0L), if (player.isPlaying) 1f else 0f)
            .addCustomAction(
                AutoLibrary.COMMAND_SHUFFLE,
                getString(R.string.car_shuffle_off),
                R.drawable.ic_car_shuffle,
            )
            .addCustomAction(
                AutoLibrary.COMMAND_LIKE,
                getString(R.string.car_like),
                R.drawable.ic_car_like,
            )
            .build()
        session.setPlaybackState(pb)
    }

    private fun loadArt(uri: Uri, player: MediaBrowser) {
        artJob?.cancel()
        artJob = scope.launch {
            val bmp = withContext(Dispatchers.IO) { decodeCompatArt(this@MeloMediaBrowserService, uri, 320) }
            if (bmp != null) {
                lastArtUri = uri
                lastArtBitmap = bmp
                syncFromPlayer(player)
            }
        }
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?,
    ): BrowserRoot = BrowserRoot(ROOT_ID, null)

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>,
    ) {
        result.sendResult(mutableListOf())
    }

    override fun onDestroy() {
        artJob?.cancel()
        scope.cancel()
        mutableToken.value = null
        browserFuture?.let(MediaBrowser::releaseFuture)
        browserFuture = null
        browser = null
        mediaSession?.apply {
            isActive = false
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    companion object {
        private const val ROOT_ID = "melo_root"
        private val mutableToken = MutableStateFlow<MediaSessionCompat.Token?>(null)
        val tokenFlow = mutableToken.asStateFlow()
        val activeToken: MediaSessionCompat.Token? get() = mutableToken.value

        fun ensureStarted(context: Context) {
            runCatching {
                context.startService(Intent(context, MeloMediaBrowserService::class.java))
            }
        }
    }
}

private fun decodeCompatArt(context: Context, uri: Uri, maxSize: Int): Bitmap? = runCatching {
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
    var sample = 1
    while (maxDim / sample > maxSize * 2) sample *= 2
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    if (decoded.width > maxSize || decoded.height > maxSize) {
        Bitmap.createScaledBitmap(decoded, maxSize, maxSize, true).also { if (it !== decoded) decoded.recycle() }
    } else decoded
}.getOrNull()
