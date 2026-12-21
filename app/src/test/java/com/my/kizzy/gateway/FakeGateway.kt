/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package com.my.kizzy.gateway

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A stand-in for Discord's gateway: a bare RFC 6455 server on loopback, so the
 * client's real socket code (Ktor over OkHttp) is what gets tested. Each test
 * scripts the server's side — HELLO, READY, a close code — and reads what the
 * client sent. Heartbeats are answered automatically unless [autoAck] is off.
 */
class FakeGateway : Closeable {
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val url: String get() = "$base/?v=9&encoding=json"
    /** What READY gives as `resume_gateway_url`: no path, no query. */
    val base: String get() = "ws://127.0.0.1:${server.localPort}"
    private val connections = LinkedBlockingQueue<Connection>()
    val all = CopyOnWriteArrayList<Connection>()

    @Volatile var autoAck = true

    init {
        thread(isDaemon = true, name = "fake-gateway") {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                val connection = Connection(socket)
                all += connection
                connections += connection
            }
        }
    }

    /** The next connection the client opens, or null if none comes within [timeoutMs]. */
    fun nextConnection(timeoutMs: Long = 5_000): Connection? = connections.poll(timeoutMs, TimeUnit.MILLISECONDS)

    override fun close() {
        runCatching { server.close() }
        all.forEach { it.close() }
    }

    inner class Connection(private val socket: Socket) : Closeable {
        private val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
        private val output: OutputStream = socket.getOutputStream()
        val received = LinkedBlockingQueue<JsonObject>()
        /** The `d` of every heartbeat, as raw JSON text. */
        val heartbeats = CopyOnWriteArrayList<String>()
        @Volatile var closedByClient = false

        init {
            handshake()
            thread(isDaemon = true, name = "fake-gateway-conn") { readLoop() }
        }

        private fun handshake() {
            val lines = mutableListOf<String>()
            val buffer = StringBuilder()
            while (true) {
                val b = input.read()
                if (b < 0) return
                if (b == '\n'.code) {
                    val line = buffer.toString().trimEnd('\r')
                    buffer.clear()
                    if (line.isEmpty()) break
                    lines += line
                } else {
                    buffer.append(b.toChar())
                }
            }
            val key = lines.first { it.startsWith("Sec-WebSocket-Key", ignoreCase = true) }.substringAfter(':').trim()
            val accept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
            )
            write(
                ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(),
            )
        }

        private fun readLoop() {
            val message = java.io.ByteArrayOutputStream()
            try {
                while (true) {
                    val b0 = input.readUnsignedByte()
                    val b1 = input.readUnsignedByte()
                    val opcode = b0 and 0x0F
                    var length = (b1 and 0x7F).toLong()
                    if (length == 126L) length = input.readUnsignedShort().toLong()
                    if (length == 127L) length = input.readLong()
                    val mask = ByteArray(4).also { if (b1 and 0x80 != 0) input.readFully(it) }
                    val payload = ByteArray(length.toInt()).also { input.readFully(it) }
                    if (b1 and 0x80 != 0) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                    when (opcode) {
                        0x1, 0x0 -> {
                            message.write(payload)
                            if (b0 and 0x80 != 0) {
                                onText(message.toString(Charsets.UTF_8))
                                message.reset()
                            }
                        }
                        0x8 -> {
                            closedByClient = true
                            runCatching { frame(0x8, payload) }
                            close()
                            return
                        }
                        0x9 -> frame(0xA, payload)
                        else -> Unit
                    }
                }
            } catch (_: Exception) {
                close()
            }
        }

        private fun onText(text: String) {
            val json = Json.parseToJsonElement(text).jsonObject
            if (json["op"]?.jsonPrimitive?.int == 1) {
                heartbeats += json["d"].toString()
                if (autoAck) send("""{"op":11}""")
                return
            }
            received += json
        }

        /** The next payload with [op] the client sent, skipping others; null on timeout. */
        fun expectOp(op: Int, timeoutMs: Long = 5_000): JsonObject? {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) return null
                val next = received.poll(left, TimeUnit.MILLISECONDS) ?: return null
                if (next["op"]?.jsonPrimitive?.int == op) return next
            }
        }

        fun hello(intervalMs: Long) = send("""{"op":10,"d":{"heartbeat_interval":$intervalMs}}""")

        fun ready(seq: Int, sessionId: String, resumeUrl: String?) = send(
            """{"op":0,"s":$seq,"t":"READY","d":{"session_id":"$sessionId",""" +
                (if (resumeUrl != null) """"resume_gateway_url":"$resumeUrl",""" else "") +
                """"user":{"id":"1"}}}""",
        )

        fun resumed(seq: Int) = send("""{"op":0,"s":$seq,"t":"RESUMED","d":null}""")

        fun send(text: String) = frame(0x1, text.toByteArray())

        /** Sends a close frame with [code], then drops the connection. */
        fun closeWith(code: Int) {
            val payload = byteArrayOf((code shr 8).toByte(), code.toByte()) + "test".toByteArray()
            runCatching { frame(0x8, payload) }
            Thread.sleep(150)
            close()
        }

        @Synchronized
        private fun frame(opcode: Int, payload: ByteArray) {
            val header = java.io.ByteArrayOutputStream()
            header.write(0x80 or opcode)
            when {
                payload.size < 126 -> header.write(payload.size)
                payload.size < 65_536 -> {
                    header.write(126); header.write(payload.size shr 8); header.write(payload.size and 0xFF)
                }
                else -> {
                    header.write(127)
                    for (shift in 56 downTo 0 step 8) header.write(((payload.size.toLong() shr shift) and 0xFF).toInt())
                }
            }
            write(header.toByteArray() + payload)
        }

        @Synchronized
        private fun write(bytes: ByteArray) {
            output.write(bytes)
            output.flush()
        }

        val isClosed: Boolean get() = socket.isClosed

        override fun close() {
            runCatching { socket.close() }
        }
    }
}
