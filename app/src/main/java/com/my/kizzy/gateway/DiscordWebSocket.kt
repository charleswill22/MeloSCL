package com.my.kizzy.gateway

import com.my.kizzy.gateway.entities.Heartbeat
import com.my.kizzy.gateway.entities.Identify.Companion.toIdentifyPayload
import com.my.kizzy.gateway.entities.Payload
import com.my.kizzy.gateway.entities.PayloadHeader
import com.my.kizzy.gateway.entities.Ready
import com.my.kizzy.gateway.entities.Resume
import com.my.kizzy.gateway.entities.op.OpCode
import com.my.kizzy.gateway.entities.op.OpCode.DISPATCH
import com.my.kizzy.gateway.entities.op.OpCode.HEARTBEAT
import com.my.kizzy.gateway.entities.op.OpCode.HEARTBEAT_ACK
import com.my.kizzy.gateway.entities.op.OpCode.HELLO
import com.my.kizzy.gateway.entities.op.OpCode.IDENTIFY
import com.my.kizzy.gateway.entities.op.OpCode.INVALID_SESSION
import com.my.kizzy.gateway.entities.op.OpCode.PRESENCE_UPDATE
import com.my.kizzy.gateway.entities.op.OpCode.RECONNECT
import com.my.kizzy.gateway.entities.op.OpCode.RESUME
import com.my.kizzy.gateway.entities.presence.Presence
import com.my.kizzy.gateway.entities.presence.isEquivalentTo
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonPrimitive
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

/**
 * Modified by Zion Huang
 *
 * The socket's whole lifecycle lives in one coroutine — [runConnectionLoop] —
 * which connects, pumps frames until the connection goes away for any reason,
 * waits out a backoff and goes round again. That shape matters on Android: this
 * socket spends most of its life behind a backgrounded app, where the radio
 * sleeping, a wifi-to-cellular handover or Discord's own idle timeout will take
 * it down repeatedly over a listening session, and every one of those has to
 * heal without the user reopening the app.
 *
 * Two failures the loop alone does not cover, and which are handled here:
 *
 *  - **Zombie sockets.** A TCP connection that dies while the radio is asleep
 *    is not reported as closed — reads simply never complete and writes are
 *    accepted into a void. Nothing in the WebSocket API distinguishes that from
 *    a quiet connection, so [startHeartbeatJob] insists on Discord's
 *    `HEARTBEAT_ACK` for every heartbeat it sends and drops the socket when one
 *    goes unanswered, and [probe] asks for one at once when the network changes.
 *
 *  - **A presence lost with its session.** Discord holds a presence for the
 *    lifetime of the gateway session and discards it when that session ends, so
 *    a reconnect leaves the profile blank until the next track change — which
 *    may be minutes away. [lastPresence] is therefore replayed as soon as a new
 *    session is ready.
 *
 * Every presence goes out through [publishLatest], one at a time and always the
 * newest: a replay and a push can no longer race each other, and a burst of
 * pushes (rapid skipping) collapses onto the last one instead of being sent one
 * frame each into Discord's rate limit.
 *
 * Nothing that carries the token is ever logged: not the IDENTIFY, not the
 * RESUME, and no payload at all — a presence names what the user is playing.
 */
open class DiscordWebSocket(
    private val token: String,
    private val os: String = "Android",
    private val browser: String = "Discord Android",
    private val device: String = "Generic Android Device",
    private val gatewayUrl: String = DEFAULT_GATEWAY_URL,
    private val timing: Timing = Timing(),
) : CoroutineScope {

    /** The gateway's clocks, overridable so a test does not wait out real minutes. */
    data class Timing(
        val initialReconnectDelayMs: Long = 1.seconds.inWholeMilliseconds,
        val maxReconnectDelayMs: Long = 60.seconds.inWholeMilliseconds,
        /** Floor on the backoff after Discord closed us for sending too much (4008). */
        val rateLimitedDelayMs: Long = 15.seconds.inWholeMilliseconds,
        /** How long a presence push waits for a session before deferring to the replay. */
        val sessionWaitTimeoutMs: Long = 20.seconds.inWholeMilliseconds,
        /** How far past a heartbeat interval an unacknowledged socket is given. */
        val staleGraceMs: Long = 15.seconds.inWholeMilliseconds,
        /** How long a network-change probe waits for its acknowledgement. */
        val probeTimeoutMs: Long = 10.seconds.inWholeMilliseconds,
        /** Discord asks for a random 1–5 s wait before identifying after an invalid session. */
        val invalidSessionMinDelayMs: Long = 1_000,
        val invalidSessionMaxDelayMs: Long = 5_000,
        /** Presence updates that may go out back to back… */
        val presenceBurst: Int = 5,
        /** …and how quickly that allowance comes back: 5 per 20 s. */
        val presenceRefillMs: Long = 4_000,
        /** Two presences whose timestamps differ by less than this are the same card. */
        val timestampToleranceMs: Long = 2_000,
        val closeTimeoutMs: Long = 2_000,
        /** Milliseconds on a clock that keeps counting while the device sleeps. */
        val clock: () -> Long = ::elapsedRealtimeMs,
    )

    private val logger = Logger.getLogger(DiscordWebSocket::class.java.name)

    @Volatile private var websocket: DefaultClientWebSocketSession? = null
    @Volatile private var sequence = 0
    @Volatile private var sessionId: String? = null
    @Volatile private var heartbeatInterval = 0L
    @Volatile private var resumeGatewayUrl: String? = null
    @Volatile private var heartbeatJob: Job? = null
    private val client: HttpClient = HttpClient {
        install(WebSockets)
    }
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * One job, not a job per attempt.
     *
     * A stored [SupervisorJob] rather than a `get()` that builds one, because
     * every `launch` on this scope reads [coroutineContext]: a getter handed each
     * coroutine a parent of its own, which left [close] with nothing to cancel
     * and every heartbeat and reconnect it was meant to stop still running.
     */
    private val supervisor = SupervisorJob()

    // A socket that drops fails whatever was writing to it at the time; that is a reconnect,
    // never a reason to take the app down with it.
    private val failures = kotlinx.coroutines.CoroutineExceptionHandler { _, error ->
        logger.warning("Gateway: ${error.javaClass.simpleName}")
    }

    override val coroutineContext: CoroutineContext = supervisor + Dispatchers.Default + failures

    /** The connect/pump/backoff loop. Reconnection is this coroutine going round again. */
    private var connectionLoop: Job? = null

    private val loopLock = Any()

    /** Set by [close], or by a close code that no retry can recover from. */
    @Volatile
    private var closed = false

    /**
     * Whether there is a session that can carry a presence — true between
     * `READY`/`RESUMED` and the socket going down.
     */
    private val sessionReady = MutableStateFlow(false)

    /**
     * Whether Discord refused the token (close 4003/4004). Terminal: the loop
     * stops, and whoever owns this socket tells the user to sign in again
     * instead of showing an account that silently publishes nothing.
     */
    private val mutableAuthRejected = MutableStateFlow(false)
    val authRejected: StateFlow<Boolean> = mutableAuthRejected.asStateFlow()

    /** Collapses the reconnect backoff on request — see [retryNow]. */
    private val retrySignal = Channel<Unit>(Channel.CONFLATED)

    /** `elapsedRealtime` of the last `HEARTBEAT_ACK` (a clock that keeps counting in deep sleep). */
    @Volatile
    private var lastAckAt = 0L

    /** A heartbeat is out and unanswered. */
    @Volatile
    private var awaitingAck = false

    /** Skip the next backoff — set when Discord itself asked us to reconnect. */
    @Volatile
    private var immediateRetry = false

    /** INVALID_SESSIONs in a row with no READY between them; see [handleInvalidSession]. */
    @Volatile
    private var invalidSessionsInARow = 0

    /** The last presence asked for, replayed after a reconnect. Timestamps are absolute. */
    @Volatile
    private var lastPresence: Presence? = null

    /** What has already been delivered on the *current* session. Cleared with the socket. */
    @Volatile
    private var deliveredPresence: Presence? = null

    /** Serialises every PRESENCE_UPDATE, so an older one can never land after a newer one. */
    private val publishLock = Mutex()
    private var presenceTokens = timing.presenceBurst.toDouble()
    private var presenceTokensAt: Long? = null

    /** Starts the connection loop if it isn't already running. */
    fun connect() {
        if (closed) return
        synchronized(loopLock) {
            if (closed || connectionLoop?.isActive == true) return
            connectionLoop = launch { runConnectionLoop() }
        }
    }

    /**
     * Asks the loop to stop waiting out its backoff and try now.
     *
     * The backoff climbs to a minute, which is the right thing while there is no
     * network and the wrong thing the moment there is something to publish.
     */
    fun retryNow() {
        if (closed) return
        retrySignal.trySend(Unit)
    }

    /**
     * Checks the connection after the network changed under it.
     *
     * A wifi-to-cellular handover leaves the old TCP connection dead without
     * closing it, and the heartbeat watchdog would only notice up to a whole
     * interval (about 41 s) later. A heartbeat now, with a short deadline on its
     * acknowledgement, finds out in seconds; with no session, the backoff is cut.
     */
    fun probe() {
        if (closed) return
        val socket = websocket
        if (!sessionReady.value || socket == null) {
            connect()
            retryNow()
            return
        }
        launch {
            val sentAt = timing.clock()
            awaitingAck = true
            if (!sendHeartBeat()) {
                dropSocket("probe could not be written", socket)
                return@launch
            }
            delay(timing.probeTimeoutMs)
            if (lastAckAt < sentAt) dropSocket("no acknowledgement after a network change", socket)
        }
    }

    private suspend fun runConnectionLoop() {
        var backoff = timing.initialReconnectDelayMs
        while (currentCoroutineContext().isActive && !closed) {
            val url = resumeGatewayUrl ?: gatewayUrl
            var connected = false
            var reachedSession = false
            var closeCode: Int? = null
            try {
                logger.info("Gateway: connecting")
                val session = client.webSocketSession(url) {
                    header("User-Agent", "Discord-Android/314013;RNA")
                    header("Accept-Language", "en-US")
                    header("Cache-Control", "no-cache")
                    header("Pragma", "no-cache")
                }
                websocket = session
                connected = true
                // Runs until the socket closes or errors, which is the only way
                // out of an attempt — including the watchdog's, which works by
                // cancelling the session underneath this.
                session.incoming.receiveAsFlow().collect { frame ->
                    if (frame is Frame.Text) {
                        val text = frame.readText()
                        // Per frame, so one payload this build doesn't understand
                        // can't take the connection down with it.
                        runCatching { onMessage(text) }
                            .onFailure {
                                if (it is CancellationException) throw it
                                logger.warning("Gateway: unreadable payload (${it.javaClass.simpleName})")
                            }
                        if (sessionReady.value) reachedSession = true
                    }
                }
                val reason = session.closeReason.await()
                closeCode = reason?.code?.toInt()
                logger.warning("Gateway: closed with code ${reason?.code}")
            } catch (cancellation: CancellationException) {
                // Dropping a socket cancels the session. If that cancellation
                // surfaces here it is the socket's, not ours, and rethrowing it
                // would end this loop with nothing left to reconnect. Only a
                // cancellation of this coroutine itself stops the loop.
                currentCoroutineContext().ensureActive()
                logger.info("Gateway: socket dropped")
            } catch (e: Exception) {
                logger.warning("Gateway: connection error (${e.javaClass.simpleName})")
            } finally {
                teardownSocket()
            }

            if (closed) break

            when (val action = closeAction(closeCode)) {
                CloseAction.AUTH_REJECTED, CloseAction.FATAL -> {
                    // Retrying with the same token or the same payload only repeats the
                    // rejection: stop, instead of looping for the life of the service.
                    logger.severe("Gateway: closed for good (code $closeCode)")
                    if (action == CloseAction.AUTH_REJECTED) mutableAuthRejected.value = true
                    closed = true
                    lastPresence = null
                    break
                }
                CloseAction.NEW_SESSION -> forgetSession()
                CloseAction.RATE_LIMITED -> backoff = backoff.coerceAtLeast(timing.rateLimitedDelayMs)
                CloseAction.RESUME -> Unit
            }

            // An attempt that died before it ever opened is evidence the resume
            // URL is stale as often as it is evidence the network is down, and
            // the base gateway will always take a fresh identify.
            if (!connected) forgetSession()

            // Only a session that actually came up proves the next attempt will
            // work. Resetting on a bare socket open let a gateway that accepts
            // and immediately closes be redialled every second, for ever.
            if (reachedSession) backoff = timing.initialReconnectDelayMs

            if (immediateRetry) {
                immediateRetry = false
                continue
            }
            // Jittered, so a Discord-wide disconnect doesn't bring every phone back at once.
            val wait = (backoff * Random.nextDouble(0.8, 1.2)).toLong()
            logger.info("Gateway: reconnecting in ${wait}ms")
            withTimeoutOrNull(wait) { retrySignal.receive() }
            backoff = (backoff * 2).coerceAtMost(timing.maxReconnectDelayMs)
        }
    }

    /** Puts the socket and everything keyed to it back to a known-down state. */
    private fun teardownSocket() {
        sessionReady.value = false
        awaitingAck = false
        deliveredPresence = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        websocket?.cancel()
        websocket = null
    }

    /** Drops what identifies a session, so the next HELLO identifies afresh. */
    private fun forgetSession() {
        resumeGatewayUrl = null
        sessionId = null
        sequence = 0
    }

    /**
     * Takes down the current socket so [runConnectionLoop] moves on to its next
     * attempt. With [expected], only if that socket is still the current one: a
     * watchdog that fires late must not take down the connection that replaced
     * the one it was watching.
     */
    private fun dropSocket(why: String, expected: DefaultClientWebSocketSession? = null) {
        val socket = websocket ?: return
        if (expected != null && socket !== expected) return
        logger.warning("Gateway: dropping socket ($why)")
        sessionReady.value = false
        socket.cancel()
    }

    private suspend fun onMessage(text: String) {
        // The header first, without building a tree of `d`: a user session is sent
        // every message and presence of every server the account is in, and only
        // a handful of payloads here need their body.
        val header = json.decodeFromString<PayloadHeader>(text)
        if (logger.isLoggable(Level.FINE)) logger.fine("Gateway: op=${header.op} event=${header.t}")
        header.s?.let { sequence = it }
        when (header.op) {
            DISPATCH -> when (header.t) {
                "READY" -> json.decodeFromString<Payload>(text).d?.let { onReady(json.decodeFromJsonElement(it)) }
                "RESUMED" -> {
                    logger.info("Gateway: session resumed")
                    onSessionReady()
                }
                else -> Unit
            }
            HEARTBEAT -> sendHeartBeat()
            HEARTBEAT_ACK -> {
                awaitingAck = false
                lastAckAt = timing.clock()
            }
            RECONNECT -> reconnectWebSocket()
            INVALID_SESSION -> handleInvalidSession(json.decodeFromString<Payload>(text).d)
            HELLO -> json.decodeFromString<Payload>(text).d?.let { handleHello(json.decodeFromJsonElement(it)) }
            else -> Unit
        }
    }

    private fun onReady(ready: Ready) {
        sessionId = ready.sessionId
        // A READY without a resume URL keeps the base gateway: appending to a null
        // used to dial "null/?v=9…", which cost a failed attempt on every drop.
        resumeGatewayUrl = ready.resumeGatewayUrl?.takeIf { it.isNotBlank() }?.let { "${it.trimEnd('/')}/?v=9&encoding=json" }
        logger.info("Gateway: ready")
        onSessionReady()
    }

    /** Opens the session for presences and puts the last one back up. */
    private fun onSessionReady() {
        invalidSessionsInARow = 0
        lastAckAt = timing.clock()
        sessionReady.value = true
        // Through publishLatest, which reads the newest presence when it sends: a
        // replay captured here and sent later could land over a newer push.
        if (lastPresence != null) launch { publishLatest() }
    }

    /**
     * Discord says the session is gone. Its `d` says whether a RESUME may still
     * work; either way it asks for a random 1–5 s wait first. The old handler
     * always re-identified after 150 ms, and a session that kept being refused
     * did so in a tight loop — each one an IDENTIFY, which Discord limits per
     * account. A few in a row now hand over to the reconnect backoff instead.
     */
    private suspend fun handleInvalidSession(d: JsonElement?) {
        val resumable = runCatching { d?.jsonPrimitive?.booleanOrNull }.getOrNull() == true
        val socket = websocket
        invalidSessionsInARow++
        if (invalidSessionsInARow > MAX_INVALID_SESSIONS_IN_A_ROW) {
            forgetSession()
            dropSocket("sessions keep being invalidated", socket)
            return
        }
        logger.warning("Gateway: invalid session (resumable=$resumable)")
        if (!resumable) forgetSession()
        delay(Random.nextLong(timing.invalidSessionMinDelayMs, timing.invalidSessionMaxDelayMs + 1))
        if (websocket !== socket) return
        if (resumable && !sessionId.isNullOrBlank()) sendResume() else sendIdentify()
    }

    private fun handleHello(hello: Heartbeat) {
        heartbeatInterval = hello.heartbeatInterval
        val socket = websocket ?: return
        launch {
            // Handshake first, then heartbeats — the order Discord's own client uses.
            if (sequence > 0 && !sessionId.isNullOrBlank()) sendResume() else sendIdentify()
        }
        startHeartbeatJob(heartbeatInterval, socket)
    }

    private suspend fun sendHeartBeat(): Boolean {
        val seq = sequence
        // An integer, or null before the first dispatch — not the string "42" or
        // "null" it used to be, which only worked because Discord is lenient.
        val d: JsonElement = if (seq == 0) JsonNull else JsonPrimitive(seq)
        return send(op = HEARTBEAT, d = d)
    }

    private fun reconnectWebSocket() {
        immediateRetry = true
        dropSocket("gateway asked us to reconnect")
    }

    private suspend fun sendIdentify() {
        logger.info("Gateway: identifying")
        // The status the user chose rides on the handshake. A hard-coded "online",
        // not away, flipped a Do-not-disturb or Idle account to Online and took the
        // phone's notifications away for as long as the first presence took.
        val chosen = lastPresence
        val status = chosen?.status ?: "online"
        send(
            op = IDENTIFY,
            d = token.toIdentifyPayload(
                os = os,
                browser = browser,
                device = device,
                status = status,
                afk = chosen?.afk ?: (status != "dnd"),
            ),
        )
    }

    private suspend fun sendResume() {
        logger.info("Gateway: resuming")
        send(op = RESUME, d = Resume(seq = sequence, sessionId = sessionId, token = token))
    }

    /**
     * Heartbeats, and the main thing that notices a socket which has stopped
     * carrying traffic without being closed. The first one waits a random part
     * of an interval, as Discord asks, so reconnecting clients spread out.
     */
    private fun startHeartbeatJob(interval: Long, socket: DefaultClientWebSocketSession) {
        heartbeatJob?.cancel()
        awaitingAck = false
        lastAckAt = timing.clock()
        heartbeatJob = launch {
            delay((interval * Random.nextDouble(0.0, 1.0)).toLong())
            while (isActive) {
                if (awaitingAck) {
                    dropSocket("heartbeat went unacknowledged", socket)
                    return@launch
                }
                awaitingAck = true
                if (!sendHeartBeat()) {
                    dropSocket("heartbeat could not be written", socket)
                    return@launch
                }
                delay(interval)
            }
        }
    }

    /**
     * Whether a presence sent right now would actually reach Discord. The ack age
     * is part of the answer: a socket whose peer has gone away still reports
     * itself open and still accepts writes.
     */
    private fun isSocketConnectedToAccount(): Boolean =
        sessionReady.value && websocket?.isActive == true && !isStale()

    private fun isStale(): Boolean {
        val interval = heartbeatInterval
        if (interval <= 0L || lastAckAt == 0L) return false
        val sinceAckMs = timing.clock() - lastAckAt
        return sinceAckMs > interval + timing.staleGraceMs
    }

    fun isWebSocketConnected(): Boolean = isSocketConnectedToAccount()

    /** Returns whether the frame was handed to a live socket. Logs the opcode, never the payload. */
    private suspend inline fun <reified T> send(op: OpCode, d: T?): Boolean {
        val socket = websocket?.takeIf { it.isActive } ?: return false
        val payload = json.encodeToString(Payload.serializer(), Payload(op = op, d = json.encodeToJsonElement(d)))
        if (logger.isLoggable(Level.FINE)) logger.fine("Gateway: sending op=$op")
        // A socket that has just dropped throws its close cause at the next write.
        return try {
            socket.send(Frame.Text(payload))
            true
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            logger.warning("Gateway: send failed (${e.javaClass.simpleName})")
            false
        }
    }

    fun close() {
        synchronized(loopLock) { closed = true }
        sessionReady.value = false
        lastPresence = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        connectionLoop?.cancel()
        connectionLoop = null
        forgetSession()
        val socket = websocket
        websocket = null
        // Closed rather than cancelled, and waited on: a presence-clear was very
        // likely queued a moment ago, and only a graceful close flushes the
        // outgoing frames before the connection goes. Bounded so a socket that is
        // already unreachable can't hold up a teardown.
        runBlocking {
            withTimeoutOrNull(timing.closeTimeoutMs) {
                runCatching { socket?.close(CloseReason(CloseReason.Codes.NORMAL, "Client closed")) }
            }
        }
        socket?.cancel()
        supervisor.cancel()
        runCatching { client.close() }
        logger.info("Gateway: closed")
    }

    /**
     * Publishes [presence], waiting for a usable session if there isn't one yet.
     *
     * Bounded: a push that times out is not lost work, because the presence it
     * was carrying is the one [onSessionReady] replays when a session comes back.
     */
    suspend fun sendActivity(presence: Presence) {
        lastPresence = presence
        if (closed) return
        // A socket that has gone quiet reports itself open, so it has to be
        // dropped rather than waited on.
        if (sessionReady.value && isStale()) dropSocket("stale before a presence push")
        connect()
        retryNow()
        val ready = withTimeoutOrNull(timing.sessionWaitTimeoutMs) {
            sessionReady.first { it }
        }
        if (ready == null) {
            logger.warning("Gateway: no session for a presence push; it will be replayed on reconnect")
            return
        }
        publishLatest()
    }

    /**
     * Publishes an activity-less presence, which is how Discord is told to clear
     * the card, and never waits for a session to do it: a presence lives only as
     * long as the session that set it, so with none there is nothing to clear.
     * Recording it as [lastPresence] makes the *clear* what a reconnect replays.
     */
    suspend fun clearActivity(status: String? = null) {
        // The card goes, the chosen status stays: a pause must not put the account back to online.
        val chosen = status ?: lastPresence?.status ?: "online"
        val presence = Presence(activities = emptyList(), afk = chosen != "dnd", status = chosen)
        lastPresence = presence
        if (closed || !isSocketConnectedToAccount()) return
        publishLatest()
    }

    /**
     * Sends whatever [lastPresence] is *now*, unless this session already shows it.
     *
     * One caller at a time, and the presence read inside the lock, so a slower
     * caller can only ever send something newer than what went before it. Rate
     * limited to [Timing.presenceBurst] updates and then one per
     * [Timing.presenceRefillMs]; while it waits, newer presences replace the one
     * it was going to send, so skipping through ten tracks costs a handful of
     * frames, not ten, and never trips Discord's rate limit (close 4008).
     */
    private suspend fun publishLatest() {
        publishLock.withLock {
            while (true) {
                val presence = lastPresence ?: return
                if (closed || !isSocketConnectedToAccount()) return
                // Timestamps are recomputed on every push, so an exact comparison
                // never matched: a seek of a few hundred ms, a codec report or a
                // speed blend resent an identical card.
                val delivered = deliveredPresence
                if (delivered != null && delivered.isEquivalentTo(presence, timing.timestampToleranceMs)) return
                val wait = takePresenceToken()
                if (wait > 0) {
                    delay(wait)
                    continue
                }
                // Recorded only if the frame actually left, so a push that arrived just
                // as the socket went down is still eligible for the replay.
                if (send(op = PRESENCE_UPDATE, d = presence)) deliveredPresence = presence
                return
            }
        }
    }

    /** Takes one presence update from the allowance; returns 0, or how long to wait for one. */
    private fun takePresenceToken(): Long {
        val now = timing.clock()
        val refill = (now - (presenceTokensAt ?: now)).toDouble() / timing.presenceRefillMs
        presenceTokens = (presenceTokens + refill).coerceAtMost(timing.presenceBurst.toDouble())
        presenceTokensAt = now
        if (presenceTokens >= 1.0) {
            presenceTokens -= 1.0
            return 0L
        }
        return ((1.0 - presenceTokens) * timing.presenceRefillMs).toLong().coerceAtLeast(1L)
    }

    internal enum class CloseAction { RESUME, NEW_SESSION, RATE_LIMITED, AUTH_REJECTED, FATAL }

    companion object {
        const val DEFAULT_GATEWAY_URL = "wss://gateway.discord.gg/?v=9&encoding=json"

        /** After this many INVALID_SESSIONs with no READY, the backoff takes over. */
        private const val MAX_INVALID_SESSIONS_IN_A_ROW = 3

        /**
         * What a close code means for the next attempt. Discord's gateway codes:
         * 4003/4004 the token is not accepted; 4010–4014 a payload this client
         * will send again unchanged; 4007/4009 and a normal close end the
         * session; 4008 is a rate limit. Anything else resumes.
         */
        internal fun closeAction(code: Int?): CloseAction = when (code) {
            4003, 4004 -> CloseAction.AUTH_REJECTED
            4010, 4011, 4012, 4013, 4014 -> CloseAction.FATAL
            4007, 4009, 1000, 1001 -> CloseAction.NEW_SESSION
            4008 -> CloseAction.RATE_LIMITED
            else -> CloseAction.RESUME
        }
    }
}

/**
 * Milliseconds since boot, counting time the device spent asleep.
 *
 * `System.nanoTime` is not that on Android — it can stop during deep sleep,
 * which is exactly when this reading matters: the point of it is to notice that
 * a lot of wall time has passed with nothing heard from Discord. So Android's
 * own clock is used where there is one, found reflectively because this module
 * is shared with the desktop and cannot import it.
 */
private val androidElapsedRealtime: java.lang.reflect.Method? = runCatching {
    Class.forName("android.os.SystemClock").getMethod("elapsedRealtime")
}.getOrNull()

internal fun elapsedRealtimeMs(): Long =
    androidElapsedRealtime?.let { runCatching { it.invoke(null) as Long }.getOrNull() }
        // The JVM's stub of the Android class answers 0; a real device never does.
        ?.takeIf { it > 0L }
        ?: (System.nanoTime() / 1_000_000L)
