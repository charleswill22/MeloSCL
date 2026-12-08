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
import android.net.Uri
import android.os.Handler
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.ForwardingTimeline
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import `in`.melo.data.soundcloud.SoundCloudAccount
import `in`.melo.data.soundcloud.SoundCloudClient
import `in`.melo.data.soundcloud.SoundCloudGoPlusException
import `in`.melo.data.soundcloud.SoundCloudPlaybackNotice
import `in`.melo.data.soundcloud.SoundCloudStreamProtocol
import `in`.melo.data.soundcloud.SoundCloudStreamResolution
import `in`.melo.data.soundcloud.SoundCloudStreamResolver
import `in`.melo.data.soundcloud.SoundCloudUris
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

/** Recent SoundCloud streaming cache kept apart from YouTube/Addon audio caches. */
@UnstableApi
internal object SoundCloudAudioCache {
    private const val LIMIT_BYTES = 300L * 1024 * 1024
    private var cache: SimpleCache? = null

    @Synchronized
    fun cache(context: Context): SimpleCache = cache ?: run {
        val app = context.applicationContext
        SimpleCache(File(app.cacheDir, "soundcloud-audio"), LeastRecentlyUsedCacheEvictor(LIMIT_BYTES), AudioCache.database(app))
            .also { cache = it }
    }
}

@UnstableApi
internal class SoundCloudStreamSources(context: Context) {
    private val http = CacheDataSource.Factory()
        .setCache(SoundCloudAudioCache.cache(context))
        .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(SoundCloudClient.mediaHttp))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    private val hlsHttp = OkHttpDataSource.Factory(SoundCloudClient.mediaHttp)
    private val noDrm = { _: MediaItem -> DrmSessionManager.DRM_UNSUPPORTED }
    private var policy: LoadErrorHandlingPolicy? = null

    fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) {
        this.policy = policy
    }

    fun create(original: MediaItem, direct: SoundCloudStreamResolution.Direct, trackId: Long): MediaSource {
        val isHls = direct.protocol == SoundCloudStreamProtocol.Hls ||
            direct.protocol == SoundCloudStreamProtocol.EncryptedHls ||
            direct.url.lowercase().contains(".m3u8")
        val item = original.buildUpon()
            .setUri(Uri.parse(direct.url))
            .setMimeType(if (isHls) MimeTypes.APPLICATION_M3U8 else null)
            .setCustomCacheKey(if (isHls) null else SoundCloudUris.cacheKey(trackId))
            .build()
        val factory: MediaSource.Factory = if (isHls) {
            HlsMediaSource.Factory(hlsHttp)
        } else {
            ProgressiveMediaSource.Factory(http)
        }
        factory.setDrmSessionManagerProvider(noDrm)
        policy?.let(factory::setLoadErrorHandlingPolicy)
        return factory.createMediaSource(item)
    }
}

/**
 * Asynchronous Media3 [CompositeMediaSource] for `sc://track/<id>` items.
 * Resolves SoundCloud transcodings off the playback thread; supports Progressive MP3,
 * standard HLS, AES-128 encrypted HLS, and automatic YouTube Music fallback for Go+ tracks.
 */
@UnstableApi
internal class SoundCloudMediaSource(
    private var mediaItem: MediaItem,
    private val trackId: Long,
    private val streams: SoundCloudStreamSources,
    private val youtubeFactory: MediaSource.Factory,
) : CompositeMediaSource<Unit>() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lookup: Job? = null
    private var child: MediaSource? = null
    private var failure: IOException? = null

    override fun getMediaItem(): MediaItem = mediaItem

    override fun canUpdateMediaItem(mediaItem: MediaItem): Boolean = false

    override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
        super.prepareSourceInternal(mediaTransferListener)
        val handler = Handler(Util.getCurrentOrMainLooper())
        val meta = mediaItem.mediaMetadata
        val title = meta.title?.toString().orEmpty()
        val artist = meta.artist?.toString().orEmpty()
        val durationMs = meta.extras?.getInt("duration") ?: 0
        lookup = scope.launch {
            val outcome = runCatching {
                withTimeoutOrNull(RESOLVE_BUDGET_MS) {
                    SoundCloudStreamResolver.resolve(
                        trackId = trackId,
                        titleHint = title,
                        artistHint = artist,
                        durationHintMs = durationMs,
                        preferHq = SoundCloudAccount.isGoPlus,
                        preferProgressive = true,
                    )
                }
            }
            val asked = coroutineContext[Job]
            handler.post { attach(asked, outcome) }
        }
    }

    private fun attach(asked: Job?, outcome: Result<SoundCloudStreamResolution?>) {
        if (asked == null || lookup !== asked) return
        val resolved = outcome.getOrNull()
        val source: MediaSource? = when (resolved) {
            is SoundCloudStreamResolution.Direct -> streams.create(mediaItem, resolved, trackId)
            is SoundCloudStreamResolution.YouTubeFallback -> {
                val ytmUri = Uri.parse("${YouTubeUris.SCHEME}://track/${resolved.videoId}")
                val fallbackItem = mediaItem.buildUpon()
                    .setUri(ytmUri)
                    .setCustomCacheKey(YouTubeUris.cacheKey(mediaItem.mediaId))
                    .build()
                youtubeFactory.createMediaSource(fallbackItem)
            }
            is SoundCloudStreamResolution.GoPlusUnavailable -> {
                SoundCloudPlaybackNotice.emitGoPlusUnavailable(resolved.trackTitle)
                failure = SoundCloudGoPlusException(resolved.trackTitle)
                null
            }
            null -> {
                val err = outcome.exceptionOrNull()
                Log.w(TAG, "SoundCloud lookup failed for $trackId: ${err?.message}")
                failure = (err as? IOException) ?: IOException("SoundCloud stream resolution failed for $trackId", err)
                null
            }
        }
        if (source == null) return
        child = source
        prepareChildSource(Unit, source)
    }

    override fun maybeThrowSourceInfoRefreshError() {
        failure?.let { throw it }
        super.maybeThrowSourceInfoRefreshError()
    }

    override fun onChildSourceInfoRefreshed(childSourceId: Unit, mediaSource: MediaSource, newTimeline: Timeline) {
        refreshSourceInfo(object : ForwardingTimeline(newTimeline) {
            override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window =
                super.getWindow(windowIndex, window, defaultPositionProjectionUs).also { it.mediaItem = mediaItem }
        })
    }

    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
        checkNotNull(child).createPeriod(id, allocator, startPositionUs)

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        child?.releasePeriod(mediaPeriod)
    }

    override fun releaseSourceInternal() {
        lookup?.cancel()
        lookup = null
        child = null
        failure = null
        super.releaseSourceInternal()
    }

    private companion object {
        const val TAG = "SoundCloudMediaSource"
        const val RESOLVE_BUDGET_MS = 15_000L
    }
}
