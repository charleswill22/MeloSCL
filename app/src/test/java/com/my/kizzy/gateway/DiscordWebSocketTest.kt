/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package com.my.kizzy.gateway

import com.my.kizzy.gateway.DiscordWebSocket.CloseAction
import com.my.kizzy.gateway.entities.presence.Activity
import com.my.kizzy.gateway.entities.presence.Presence
import com.my.kizzy.gateway.entities.presence.Timestamps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

/**
 * The gateway client against a scripted server on loopback: tested with a
 * double, not against Discord. What Discord itself accepts (the identify
 * properties, the presence fields) still needs a real account to confirm.
 */
class DiscordWebSocketTest {
    private val gateway = FakeGateway()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sockets = mutableListOf<DiscordWebSocket>()

    private fun socket(timing: DiscordWebSocket.Timing = FAST): DiscordWebSocket =
        DiscordWebSocket(TOKEN, gatewayUrl = gateway.url, timing = timing).also { sockets += it }

    @After fun tearDown() {
        scope.cancel()
        sockets.forEach { runCatching { it.close() } }
        gateway.close()
    }

    private fun presence(title: String, start: Long = 1_000_000L, status: String = "online") = Presence(
        activities = listOf(
            Activity(name = "Melo", details = title, state = "Artist", type = 2, timestamps = Timestamps(start, start + 200_000)),
        ),
        afk = status != "dnd",
        status = status,
    )

    /** Opens a session: HELLO, the client's IDENTIFY, READY. Returns the connection and the identify. */
    private fun openSession(
        socket: DiscordWebSocket,
        interval: Long = 5_000,
        resumeUrl: String? = gateway.base,
    ): Pair<FakeGateway.Connection, JsonObject> {
        socket.connect()
        val connection = assertNotNull(gateway.nextConnection())
        connection.hello(interval)
        val identify = assertNotNull(connection.expectOp(2))
        connection.ready(seq = 1, sessionId = "session-1", resumeUrl = resumeUrl)
        waitUntil { socket.isWebSocketConnected() }
        return connection to identify
    }

    private fun JsonObject.details(): String? =
        this["d"]!!.jsonObject["activities"]!!.jsonArray.firstOrNull()?.jsonObject?.get("details")?.jsonPrimitive?.content

    @Test fun identifiesWithTheChosenStatusAndPublishes(): Unit = runBlocking {
        val socket = socket()
        scope.launch { socket.sendActivity(presence("Song", status = "dnd")) }
        val connection = assertNotNull(gateway.nextConnection())
        connection.hello(5_000)
        val identify = assertNotNull(connection.expectOp(2))["d"]!!.jsonObject
        assertEquals(TOKEN, identify["token"]!!.jsonPrimitive.content)
        // Not the hard-coded "online", which flipped a Do-not-disturb account.
        assertEquals("dnd", identify["presence"]!!.jsonObject["status"]!!.jsonPrimitive.content)
        assertFalse(identify["presence"]!!.jsonObject["afk"]!!.jsonPrimitive.boolean)
        connection.ready(1, "session-1", gateway.base)
        val update = assertNotNull(connection.expectOp(3))
        assertEquals("Song", update.details())
    }

    @Test fun neverLogsTheTokenAndResumesWithReplay(): Unit = runBlocking {
        val records = CopyOnWriteArrayList<String>()
        val logger = Logger.getLogger(DiscordWebSocket::class.java.name)
        val handler = object : Handler() {
            override fun publish(record: LogRecord) { records += "${record.message} ${record.parameters?.joinToString().orEmpty()}" }
            override fun flush() = Unit
            override fun close() = Unit
        }
        val previousLevel = logger.level
        logger.level = Level.ALL
        logger.addHandler(handler)
        try {
            val socket = socket()
            val (first, _) = openSession(socket)
            scope.launch { socket.sendActivity(presence("Before drop")) }
            assertNotNull(first.expectOp(3))
            first.send("""{"op":0,"s":7,"t":"MESSAGE_CREATE","d":{"content":"hi"}}""")
            Thread.sleep(100)
            // Discord going away without invalidating the session: the client resumes it.
            first.closeWith(4000)
            val second = assertNotNull(gateway.nextConnection())
            second.hello(5_000)
            val resume = assertNotNull(second.expectOp(6))["d"]!!.jsonObject
            assertEquals(TOKEN, resume["token"]!!.jsonPrimitive.content)
            assertEquals("session-1", resume["session_id"]!!.jsonPrimitive.content)
            assertEquals(7, resume["seq"]!!.jsonPrimitive.int)
            second.resumed(8)
            // The card comes back with the session, without waiting for a track change.
            assertEquals("Before drop", assertNotNull(second.expectOp(3)).details())
        } finally {
            logger.removeHandler(handler)
            logger.level = previousLevel
        }
        assertTrue("something was logged", records.isNotEmpty())
        // The RESUME used to be logged whole, token and all.
        assertTrue(records.none { it.contains(TOKEN) })
        // And so was every presence, naming what the user was listening to.
        assertTrue(records.none { it.contains("Before drop") })
    }

    @Test fun heartbeatsCarryTheSequenceAsAnInteger() {
        val socket = socket()
        socket.connect()
        val connection = assertNotNull(gateway.nextConnection())
        connection.hello(150)
        assertNotNull(connection.expectOp(2))
        waitUntil { connection.heartbeats.isNotEmpty() }
        assertEquals("null", connection.heartbeats.first())
        connection.ready(seq = 5, sessionId = "s", resumeUrl = null)
        waitUntil { connection.heartbeats.any { it == "5" } }
        // Never the strings "null" or "5" it used to send.
        assertTrue(connection.heartbeats.none { it.startsWith("\"") })
    }

    @Test fun aRefusedTokenStopsReconnecting() {
        val socket = socket()
        val (connection, _) = openSession(socket)
        connection.closeWith(4004)
        waitUntil { socket.authRejected.value }
        assertNull("redialled with a refused token", gateway.nextConnection(1_000))
    }

    @Test fun aNonResumableInvalidSessionIdentifiesAgain() {
        val socket = socket()
        socket.connect()
        val connection = assertNotNull(gateway.nextConnection())
        connection.hello(5_000)
        assertNotNull(connection.expectOp(2))
        connection.send("""{"op":9,"d":false}""")
        assertNotNull(connection.expectOp(2, timeoutMs = 2_000))
    }

    @Test fun aResumableInvalidSessionResumes() {
        val socket = socket()
        val (connection, _) = openSession(socket)
        connection.send("""{"op":0,"s":3,"t":"TYPING_START","d":{}}""")
        connection.send("""{"op":9,"d":true}""")
        val resume = assertNotNull(connection.expectOp(6, timeoutMs = 2_000))["d"]!!.jsonObject
        assertEquals("session-1", resume["session_id"]!!.jsonPrimitive.content)
    }

    @Test fun invalidSessionsInARowHandOverToTheBackoff() {
        val socket = socket()
        socket.connect()
        val connection = assertNotNull(gateway.nextConnection())
        connection.hello(5_000)
        assertNotNull(connection.expectOp(2))
        repeat(3) {
            connection.send("""{"op":9,"d":false}""")
            assertNotNull(connection.expectOp(2, timeoutMs = 2_000))
        }
        connection.send("""{"op":9,"d":false}""")
        // The fourth gets no identify on this socket: it is dropped and a new one is dialled.
        assertNull(connection.expectOp(2, timeoutMs = 300))
        assertNotNull(gateway.nextConnection(3_000))
    }

    @Test fun aSocketThatClosesBeforeReadyBacksOff() {
        // The backoff used to reset as soon as a socket opened, so a gateway that
        // accepted and then closed before READY was redialled every second forever.
        val socket = socket(FAST.copy(initialReconnectDelayMs = 100, maxReconnectDelayMs = 2_000))
        socket.connect()
        val openedAt = mutableListOf<Long>()
        repeat(4) {
            val connection = assertNotNull(gateway.nextConnection(5_000))
            openedAt += System.nanoTime() / 1_000_000
            connection.closeWith(1000)
        }
        val gaps = openedAt.zipWithNext { a, b -> b - a }
        assertTrue("the wait did not grow: $gaps", gaps.last() > gaps.first() * 2)
    }

    @Test fun anUnansweredHeartbeatReconnects() {
        // The watchdog drops a socket whose heartbeats go unanswered; the loop must dial again.
        val socket = socket()
        gateway.autoAck = false
        openSession(socket, interval = 150)
        assertNotNull("no reconnect after a dead socket", gateway.nextConnection(3_000))
    }

    @Test fun aNetworkChangeProbeFindsADeadSocket() {
        val socket = socket()
        openSession(socket, interval = 60_000)
        gateway.autoAck = false
        socket.probe()
        assertNotNull(gateway.nextConnection(3_000))
    }

    @Test fun theSameCardIsNotSentTwice(): Unit = runBlocking {
        val socket = socket()
        val (connection, _) = openSession(socket)
        socket.sendActivity(presence("Song", start = 1_000_000))
        assertNotNull(connection.expectOp(3))
        // A recomputed position half a second off is the same card.
        socket.sendActivity(presence("Song", start = 1_000_500))
        assertNull(connection.expectOp(3, timeoutMs = 400))
        // A real seek is not.
        socket.sendActivity(presence("Song", start = 1_010_000))
        assertNotNull(connection.expectOp(3))
    }

    @Test fun rapidPushesCollapseOntoTheNewest(): Unit = runBlocking {
        val socket = socket(FAST.copy(presenceBurst = 1, presenceRefillMs = 500))
        val (connection, _) = openSession(socket)
        socket.sendActivity(presence("A"))
        assertEquals("A", assertNotNull(connection.expectOp(3)).details())
        listOf("B", "C", "D").forEach { title ->
            scope.launch { socket.sendActivity(presence(title)) }
            Thread.sleep(30)
        }
        assertEquals("D", assertNotNull(connection.expectOp(3, timeoutMs = 2_000)).details())
        assertNull("a superseded card was sent", connection.expectOp(3, timeoutMs = 700))
    }

    @Test fun clearingKeepsTheChosenStatus(): Unit = runBlocking {
        val socket = socket()
        val (connection, _) = openSession(socket)
        socket.sendActivity(presence("Song", status = "idle"))
        assertNotNull(connection.expectOp(3))
        socket.clearActivity()
        val clear = assertNotNull(connection.expectOp(3))["d"]!!.jsonObject
        assertTrue(clear["activities"]!!.jsonArray.isEmpty())
        assertEquals("idle", clear["status"]!!.jsonPrimitive.content)
    }

    @Test fun closeCodesDecideTheNextAttempt() {
        assertEquals(CloseAction.AUTH_REJECTED, DiscordWebSocket.closeAction(4004))
        assertEquals(CloseAction.AUTH_REJECTED, DiscordWebSocket.closeAction(4003))
        assertEquals(CloseAction.FATAL, DiscordWebSocket.closeAction(4012))
        assertEquals(CloseAction.FATAL, DiscordWebSocket.closeAction(4014))
        assertEquals(CloseAction.NEW_SESSION, DiscordWebSocket.closeAction(4007))
        assertEquals(CloseAction.NEW_SESSION, DiscordWebSocket.closeAction(4009))
        assertEquals(CloseAction.RATE_LIMITED, DiscordWebSocket.closeAction(4008))
        assertEquals(CloseAction.RESUME, DiscordWebSocket.closeAction(4000))
        assertEquals(CloseAction.RESUME, DiscordWebSocket.closeAction(null))
    }

    private fun waitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("condition not met in ${timeoutMs}ms")
            Thread.sleep(10)
        }
    }

    private fun <T> assertNotNull(value: T?): T {
        org.junit.Assert.assertNotNull(value)
        return value!!
    }

    private fun <T> assertNotNull(message: String, value: T?): T {
        org.junit.Assert.assertNotNull(message, value)
        return value!!
    }

    private companion object {
        /** Not a real token: tests never carry one. */
        const val TOKEN = "test-token-not-a-real-credential"

        val FAST = DiscordWebSocket.Timing(
            initialReconnectDelayMs = 50,
            maxReconnectDelayMs = 200,
            rateLimitedDelayMs = 300,
            sessionWaitTimeoutMs = 3_000,
            staleGraceMs = 300,
            probeTimeoutMs = 300,
            invalidSessionMinDelayMs = 10,
            invalidSessionMaxDelayMs = 30,
            closeTimeoutMs = 500,
            clock = { System.nanoTime() / 1_000_000L },
        )
    }
}
