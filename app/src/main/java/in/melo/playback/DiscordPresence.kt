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
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.Player
import `in`.melo.data.NetworkMonitor
import `in`.melo.data.discord.CardStyle
import `in`.melo.data.discord.DiscordAccountStore
import `in`.melo.data.discord.DiscordRPC
import `in`.melo.data.discord.DiscordSessionState
import `in`.melo.data.discord.DiscordTrack
import `in`.melo.data.discord.PresenceCard
import `in`.melo.data.settings.MixSettings
import `in`.melo.data.isLocalTrackId
import `in`.melo.data.preferences.AppSettings
import `in`.melo.data.preferences.SettingsStore
import `in`.melo.data.youtube.TrackMatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the Discord presence in step with playback.
 *
 * Only a change Discord can show needs a new presence: between them Discord
 * counts the bar down on its own clock from the timestamps it was given. Every
 * player change is funnelled through [sync], once per batch of events, and a
 * push that would put up the same card as the one already up is not sent.
 *
 * The card follows the listener's intent, not the decoder: it stays up through a
 * buffering stall (a streamed track change, a seek) and goes when the user pauses,
 * playback ends or fails, or another app takes the audio focus. Reading
 * `isPlaying` instead cleared and re-sent the card around every stall.
 *
 * Nothing here can stop the music: every call into Discord runs off the main
 * thread in the service's supervised scope, and a failure is logged and dropped.
 */
internal class DiscordPresence(
    private val context: Context,
    private val player: Player,
    private val scope: CoroutineScope,
) : AutoCloseable {
    private val settings = SettingsStore.get(context)
    private val accounts = DiscordAccountStore.get(context)

    /** The account's token while presence is wanted (switch on, online), else null. */
    private var token: String? = null
    private var rpc: DiscordRPC? = null
    private var rejectionWatch: Job? = null
    private var updateJob: Job? = null
    private var idleJob: Job? = null
    /** The card that is up or on its way up; null when none is. */
    private var lastCard: PresenceCard? = null
    private var networkListener: AutoCloseable? = null
    private val collectors = mutableListOf<Job>()
    private var closed = false
    /** Whether a card should be up now, readable from the IO threads that publish it. */
    @Volatile private var showingNow = false

    private val listener = object : Player.Listener {
        // One call per batch: a track change arrives as a transition, a discontinuity,
        // a state change and a tracks change, and used to be three or four pushes.
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(*SYNC_EVENTS)) sync()
        }
    }

    fun start() {
        showingNow = wantsCard()
        player.addListener(listener)

        // The account, the switch and offline mode decide whether there is a
        // connection at all; everything else is a field of a payload that can be
        // re-sent over the connection already open.
        collectors += scope.launch {
            combine(accounts.account, settings.settings) { account, s ->
                account?.token?.takeIf { s.discordRpcEnabled && !s.offlineMode && it.isNotBlank() }
            }.distinctUntilChanged().collect { next ->
                if (next != token) DiscordSessionState.reset()
                token = next
                // Torn down first, so switching accounts cannot leave the old
                // one's socket publishing under a profile that was disconnected.
                teardownRpc()
                // Otherwise turning the switch on would look like it did nothing for a whole song.
                if (next != null) sync()
            }
        }

        collectors += scope.launch {
            settings.settings.map { it.cardFields() }.distinctUntilChanged()
                // The first value arrives at start, before anything changed.
                .drop(1)
                .collect { sync() }
        }

        // With no card up (paused, stopped) a new status still goes out at once.
        collectors += scope.launch {
            settings.settings.map { it.discordStatus }.distinctUntilChanged().drop(1).collect { status ->
                val current = rpc ?: return@collect
                if (showingNow) return@collect
                launch(Dispatchers.IO) { runCatching { current.setStatus(status) } }
            }
        }

        // A network coming back or changing: the gateway heals itself, but its
        // backoff climbs to a minute, and a socket that outlived a handover is
        // dead without knowing it. The probe finds out in seconds and the
        // reconnect replays the card.
        networkListener = NetworkMonitor.onConnectionsInvalidated {
            scope.launch {
                val current = rpc ?: return@launch
                if (!NetworkMonitor.online.value) return@launch
                withContext(Dispatchers.IO) { runCatching { current.wakeUp() } }
            }
        }
    }

    private fun wantsCard(): Boolean =
        presenceShouldShow(player.playWhenReady, player.playbackState, player.playbackSuppressionReason)

    /** Puts up, refreshes or takes down the card to match the player. */
    private fun sync() {
        if (closed) return
        showingNow = wantsCard()
        if (showingNow) push() else clear()
    }

    private fun AppSettings.cardFields(): List<Any> = listOf(
        discordUseDetails, discordStatus, discordActivityType, discordActivityName,
        discordButton1Text, discordButton1Visible, discordButton2Text, discordButton2Visible,
        discordShowAudioQuality,
    )

    private fun AppSettings.cardStyle() = CardStyle(
        useDetails = discordUseDetails,
        status = discordStatus,
        activityType = discordActivityType,
        activityName = discordActivityName,
        button1Text = discordButton1Text,
        button1Visible = discordButton1Visible,
        button2Text = discordButton2Text,
        button2Visible = discordButton2Visible,
    )

    /**
     * The connection, made on first use. Not at start: a listener who never plays
     * anything never opens a gateway session, and one closed after a long pause
     * comes back with the next track.
     */
    private fun ensureRpc(): DiscordRPC? {
        rpc?.let { return it }
        val t = token ?: return null
        if (DiscordSessionState.authRejected.value) return null
        val created = DiscordRPC(context, t)
        rpc = created
        rejectionWatch = scope.launch {
            created.authRejected.first { it }
            Log.w(TAG, "Discord refused the stored sign-in; presence stopped until the account is connected again")
            DiscordSessionState.markRejected()
            if (rpc === created) teardownRpc()
        }
        return created
    }

    /** Publishes the current track. A no-op with no account connected, the usual case. */
    private fun push() {
        val item = player.currentMediaItem ?: return
        val track = item.toDiscordTrack() ?: return
        val current = ensureRpc() ?: return
        // Read here, on the player's thread, with the time it was read: by the time
        // the IO job runs the queue may have moved on and the clock certainly has.
        val sampledAt = System.currentTimeMillis()
        val positionMs = player.currentPosition.coerceAtLeast(0L)
        val durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
            ?: item.mediaMetadata.extras?.getInt("duration")?.toLong()?.takeIf { it > 0 } ?: 0L
        // The speed the listener set: AutoMix retunes the player through a blend,
        // which is not a speed anyone chose and would put a rate on the title.
        val speed = MixSettings.playbackSpeed.value
        val s = settings.settings.value
        val card = PresenceCard(
            track = track,
            positionMs = positionMs,
            durationMs = durationMs,
            speed = speed,
            sampledAtMs = sampledAt,
            style = s.cardStyle(),
            audioQuality = discordAudioQualityLine().takeIf { s.discordShowAudioQuality },
        )
        // Checked before anything is cancelled, so an identical push can't abort
        // the one still carrying this card.
        if (card.sameAs(lastCard)) return
        lastCard = card
        idleJob?.cancel(); idleJob = null

        val previous = updateJob
        previous?.cancel()
        updateJob = scope.launch(Dispatchers.IO) {
            // After the one before it has stopped, or a late card could land over a newer one.
            previous?.join()
            // Paused while this waited: a card for a stopped track must not go up.
            if (!showingNow) return@launch
            current.updateSong(
                track = card.track,
                currentPlaybackTimeMillis = card.positionMs,
                durationMillis = card.durationMs,
                playbackSpeed = card.speed,
                useDetails = card.style.useDetails,
                status = card.style.status,
                button1Text = card.style.button1Text,
                button1Visible = card.style.button1Visible,
                button2Text = card.style.button2Text,
                button2Visible = card.style.button2Visible,
                activityType = card.style.activityType,
                activityName = card.style.activityName,
                audioQuality = card.audioQuality,
                sampledAtMillis = card.sampledAtMs,
            ).onFailure { Log.w(TAG, "Discord presence failed: ${it.javaClass.simpleName}") }
            // Paused while it was being sent: take it down again.
            if (!showingNow) runCatching { current.close() }
        }
    }

    /** Takes the card down but keeps the socket for a while, so resuming needs no reconnect. */
    private fun clear() {
        val current = rpc ?: return
        scheduleIdleDisconnect()
        if (lastCard == null) return
        lastCard = null
        val previous = updateJob
        previous?.cancel()
        updateJob = scope.launch(Dispatchers.IO) {
            // Behind any card still being sent, so the clear is what Discord ends up with.
            previous?.join()
            runCatching { current.close() }
        }
    }

    /**
     * Closes the gateway after [IDLE_DISCONNECT_MS] with nothing playing.
     *
     * A user session receives every message and presence of every server the
     * account is in, and heartbeats every 40 seconds; holding one open through
     * an evening of paused music cost battery and data for a card nobody saw.
     */
    private fun scheduleIdleDisconnect() {
        if (idleJob?.isActive == true) return
        idleJob = scope.launch {
            delay(IDLE_DISCONNECT_MS)
            if (!showingNow) teardownRpc()
        }
    }

    /** Closes the connection, clearing the card first if one is up. */
    private suspend fun teardownRpc() {
        updateJob?.cancel(); updateJob = null
        idleJob?.takeIf { it !== currentCoroutineContext()[Job] }?.cancel()
        idleJob = null
        rejectionWatch?.takeIf { it !== currentCoroutineContext()[Job] }?.cancel()
        rejectionWatch = null
        val old = rpc ?: return
        rpc = null
        val wasUp = lastCard != null
        lastCard = null
        // Bounded: closing waits for the clear frame to leave, and a hung teardown
        // would read as a switch that stopped working.
        withContext(Dispatchers.IO + NonCancellable) {
            withTimeoutOrNull(TEARDOWN_TIMEOUT_MS) { if (wasUp) runCatching { old.close() } }
            runCatching { old.closeRPC() }
        }
    }

    /** The playing stream's format: "Lossless · FLAC · 44.1 kHz", or "OPUS · 48.0 kHz" for a lossy one. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun discordAudioQualityLine(): String? {
        val group = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected } ?: return null
        val format = (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat) ?: return null
        val mime = format.sampleMimeType
        val lossless = mime == MimeTypes.AUDIO_FLAC || mime == MimeTypes.AUDIO_ALAC ||
            mime == MimeTypes.AUDIO_RAW || mime == MimeTypes.AUDIO_WAV
        val bitrate = listOf(format.bitrate, format.averageBitrate, format.peakBitrate).firstOrNull { it > 0 }
        val specs = `in`.melo.data.audioQualityLabel(mime, format.sampleRate.takeIf { it > 0 }, bitrate).ifEmpty { return null }
        val hiRes = lossless && (format.sampleRate > 48_000)
        return listOfNotNull(if (hiRes) "Hi-Res Lossless" else if (lossless) "Lossless" else null, specs).joinToString(" · ")
    }

    private fun MediaItem.toDiscordTrack(): DiscordTrack? {
        val meta = mediaMetadata
        val title = meta.title?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val videoId = discordVideoId(mediaId, localConfiguration?.uri)
        return DiscordTrack(
            title = title,
            artist = meta.artist?.toString().orEmpty(),
            album = meta.extras?.getString("album").orEmpty(),
            artworkUrl = CarArtworkProvider.sourceOf(meta.artworkUri),
            videoId = videoId,
        )
    }

    override fun close() {
        closed = true
        showingNow = false
        player.removeListener(listener)
        networkListener?.close(); networkListener = null
        collectors.forEach { it.cancel() }; collectors.clear()
        updateJob?.cancel(); updateJob = null
        idleJob?.cancel(); idleJob = null
        rejectionWatch?.cancel(); rejectionWatch = null
        val old = rpc ?: return
        rpc = null
        val wasUp = lastCard != null
        lastCard = null
        // The service scope is about to be cancelled, so this outlives it on its own.
        CoroutineScope(Dispatchers.IO + NonCancellable).launch {
            withTimeoutOrNull(TEARDOWN_TIMEOUT_MS) { if (wasUp) runCatching { old.close() } }
            runCatching { old.closeRPC() }
        }
    }

    private companion object {
        const val TAG = "MeloDiscord"
        const val TEARDOWN_TIMEOUT_MS = 2_000L
        const val IDLE_DISCONNECT_MS = 5 * 60_000L

        val SYNC_EVENTS = intArrayOf(
            Player.EVENT_PLAY_WHEN_READY_CHANGED,
            Player.EVENT_PLAYBACK_STATE_CHANGED,
            Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED,
            Player.EVENT_IS_PLAYING_CHANGED,
            Player.EVENT_MEDIA_ITEM_TRANSITION,
            Player.EVENT_POSITION_DISCONTINUITY,
            // The stream's format is known a moment after the track starts.
            Player.EVENT_TRACKS_CHANGED,
            // The timestamps have the rate divided out, so a new rate invalidates them.
            Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
            // A title or cover that arrives after the track started.
            Player.EVENT_MEDIA_METADATA_CHANGED,
        )
    }
}

/**
 * Whether the card should be up: the listener wants playback, nothing has taken
 * the audio away (a call, another app's focus), and the player is playing or
 * getting there. Buffering counts: it is the gap at every streamed track change
 * and seek, and taking the card down for it made the card flicker.
 */
internal fun presenceShouldShow(playWhenReady: Boolean, playbackState: Int, suppressionReason: Int): Boolean =
    playWhenReady &&
        suppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
        (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)

/** The YouTube Music video a track plays from, or null for a device file or an unmatched track. */
internal fun discordVideoId(mediaId: String, uri: android.net.Uri?): String? = when {
    isLocalTrackId(mediaId) -> null
    uri == null || !YouTubeUris.isYouTube(uri) -> null
    uri.authority == "track" -> uri.lastPathSegment
    uri.authority == "match" -> uri.lastPathSegment?.let(TrackMatcher::known)
    else -> null
}
